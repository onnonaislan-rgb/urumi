package com.urumi.core.chat

import com.urumi.core.memory.MemoryExtractor
import com.urumi.core.memory.MemoryStore
import com.urumi.core.research.Research
import com.urumi.core.research.ResearchDecider
import com.urumi.core.research.ResearchManager
import com.urumi.core.settings.AppSettings
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class GenerationParams(
    val maxTokens: Int,
    val temperature: Float,
    val topK: Int,
    val topP: Float,
    val repetitionPenalty: Float,
)

data class GenerationStats(val tokens: Int, val tokensPerSecond: Float, val hitLimit: Boolean)

/** The local model. There is deliberately no remote implementation. */
interface TextEngine {
    val contextSize: Int
    /** Loads the model if it was released. Throws when it cannot be loaded. */
    suspend fun ensureLoaded()
    suspend fun countTokens(text: String): Int
    suspend fun generate(prompt: String, params: GenerationParams, onText: (String) -> Unit): GenerationStats
    fun cancel()
}

enum class ChatStatus(val label: String) {
    IDLE(""),
    THINKING("Thinking locally"),
    SEARCHING("Searching online"),
    READING("Reading sources"),
    GENERATING("Generating an answer"),
}

data class ChatState(
    val conversations: List<Conversation> = emptyList(),
    val current: Conversation = Conversation(),
    val status: ChatStatus = ChatStatus.IDLE,
    val streaming: String = "",
    val error: String? = null,
    val memorySuggestion: String? = null,
    val memoryNotice: String? = null,
) {
    val busy get() = status != ChatStatus.IDLE
}

class ChatManager(
    private val engine: TextEngine,
    private val store: ConversationStore,
    private val memories: MemoryStore,
    private val research: ResearchManager,
    private val settings: () -> AppSettings,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
    private val today: () -> String = { java.time.LocalDate.now().toString() },
) {
    private val _state = MutableStateFlow(ChatState())
    val state: StateFlow<ChatState> = _state.asStateFlow()
    private val stopped = AtomicBoolean(false)
    private var job: Job? = null

    fun load() {
        val all = store.list()
        _state.value = ChatState(conversations = all, current = all.firstOrNull() ?: Conversation())
    }

    fun newChat() {
        if (_state.value.busy) return
        _state.update { it.copy(current = Conversation(), error = null, memorySuggestion = null, memoryNotice = null) }
    }

    fun open(id: String) {
        if (_state.value.busy) return
        val found = _state.value.conversations.firstOrNull { it.id == id } ?: return
        _state.update { it.copy(current = found, error = null, memorySuggestion = null, memoryNotice = null) }
    }

    fun delete(id: String) {
        if (_state.value.busy) return
        store.delete(id)
        val all = store.list()
        _state.update { it.copy(conversations = all, current = if (it.current.id == id) Conversation() else it.current) }
    }

    fun clearAll() {
        stop()
        store.clear()
        _state.value = ChatState()
    }

    fun send(text: String) {
        val message = text.trim()
        if (message.isEmpty() || _state.value.busy) return
        val s = settings()
        var notice: String? = null
        var suggestion: String? = null
        val explicit = MemoryExtractor.explicit(message)
        if (s.useMemory && explicit != null) {
            if (memories.add(explicit, now()) != null) notice = "Saved to memory: $explicit"
        } else if (s.useMemory && s.suggestMemories) {
            val found = MemoryExtractor.suggestion(message)
            if (found != null && memories.all().none { it.text.equals(found, true) }) {
                if (s.autoSaveMemories) {
                    memories.add(found, now())
                    notice = "Saved to memory: $found"
                } else suggestion = found
            }
        }
        val before = _state.value.current
        val conversation = before.copy(
            title = if (before.messages.isEmpty()) message.lineSequence().first().take(48) else before.title,
            updated = now(),
            messages = before.messages + Message(role = Role.USER, text = message, time = now()),
        )
        persist(conversation)
        _state.update { it.copy(memorySuggestion = suggestion, memoryNotice = notice) }
        answer(conversation)
    }

    /** Drops the last answer and generates it again. */
    fun regenerate() {
        if (_state.value.busy) return
        val current = _state.value.current
        val index = current.messages.indexOfLast { it.role == Role.USER }
        if (index < 0) return
        val conversation = current.copy(messages = current.messages.take(index + 1), updated = now())
        persist(conversation)
        answer(conversation)
    }

    fun stop() {
        if (!_state.value.busy) return
        stopped.set(true)
        engine.cancel()
    }

    fun resolveSuggestion(save: Boolean) {
        val text = _state.value.memorySuggestion ?: return
        if (save) memories.add(text, now())
        _state.update { it.copy(memorySuggestion = null, memoryNotice = if (save) "Saved to memory: $text" else null) }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    private fun answer(conversation: Conversation) {
        stopped.set(false)
        _state.update { it.copy(status = ChatStatus.THINKING, streaming = "", error = null) }
        job = scope.launch {
            val partial = StringBuilder()
            var sources = emptyList<Source>()
            var note: String? = null
            try {
                val s = settings()
                val question = conversation.messages.last().text
                var found = Research()
                val kind = research.needed(question, s)
                if (kind != ResearchDecider.Kind.NONE) {
                    setStatus(ChatStatus.SEARCHING)
                    found = withContext(io) {
                        research.research(question, kind, s, { setStatus(ChatStatus.READING) }, { stopped.get() })
                    }
                }
                sources = found.sources
                note = found.note
                if (stopped.get()) return@launch finish(conversation, "", sources, "Stopped", 0f)

                setStatus(ChatStatus.THINKING)
                engine.ensureLoaded()
                var current = conversation
                var built = prompt(current, s, found)
                if (built.droppedMessages > current.summarized) {
                    current = summarize(current, built.droppedMessages)
                    built = prompt(current, s, found)
                }
                if (stopped.get()) return@launch finish(current, "", sources, "Stopped", 0f)

                setStatus(ChatStatus.GENERATING)
                val stats = engine.generate(built.prompt, params(s, s.maxResponseTokens)) { piece ->
                    partial.append(piece)
                    val soFar = partial.toString()
                    _state.update { it.copy(streaming = soFar) }
                }
                val ending = when {
                    stopped.get() -> "Stopped"
                    stats.hitLimit -> "Length limit reached"
                    else -> null
                }
                note = listOfNotNull(note, ending).joinToString(" ").ifEmpty { null }
                finish(current, partial.toString(), sources, note, stats.tokensPerSecond)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (partial.isNotEmpty()) finish(conversation, partial.toString(), sources, "Interrupted", 0f)
                _state.update { it.copy(status = ChatStatus.IDLE, streaming = "", error = e.message ?: "Generation failed") }
            }
        }
    }

    private fun setStatus(status: ChatStatus) = _state.update { it.copy(status = status) }

    private suspend fun prompt(conversation: Conversation, s: AppSettings, found: Research): PromptBuilder.Result {
        val system = buildString {
            append("You are Urumi, a helpful assistant running privately on the user's phone. Answer clearly and briefly. ")
            append("If you are not sure, say so. Today's date is ${today()}.")
            if (found.context.isEmpty() && found.note != null) append(" You have no online information for this question.")
            if (s.useMemory) {
                val facts = memories.relevant(conversation.messages.last().text)
                if (facts.isNotEmpty()) append("\nThings the user asked you to remember:\n" + facts.joinToString("\n") { "- ${it.text}" })
            }
            if (conversation.summary.isNotEmpty()) append("\nEarlier in this conversation: ${conversation.summary}")
        }
        // Summarised messages are not repeated.
        val history = conversation.messages.drop(conversation.summarized.coerceAtMost(conversation.messages.size - 1))
        val counts = HashMap<String, Int>()
        // Token counting is a native call, so measure every candidate piece up front.
        suspend fun measure(text: String) = counts.getOrPut(text) { engine.countTokens(text) }
        var built: PromptBuilder.Result
        while (true) {
            val missing = mutableListOf<String>()
            built = PromptBuilder.build(system, history, engine.contextSize, s.maxResponseTokens, { text ->
                counts[text] ?: run { missing += text; text.length / 4 + 1 }
            }, found.context)
            if (missing.isEmpty()) break
            missing.forEach { measure(it) }
        }
        val dropped = built.droppedMessages + (conversation.messages.size - history.size)
        return PromptBuilder.Result(built.prompt, dropped)
    }

    /** Uses the local model to condense messages that no longer fit. */
    private suspend fun summarize(conversation: Conversation, upTo: Int): Conversation {
        val old = conversation.messages.subList(conversation.summarized, upTo)
        val transcript = old.joinToString("\n") { "${if (it.role == Role.USER) "User" else "Urumi"}: ${it.text.take(300)}" }
            .takeLast(engine.contextSize * 2)
        val request = Message(text = "Summarize this conversation in at most 80 words.\n${conversation.summary}\n$transcript")
        val built = PromptBuilder.build("You write short, factual summaries.", listOf(request), engine.contextSize, 160, { it.length / 3 + 1 })
        val text = StringBuilder()
        engine.generate(built.prompt, params(settings(), 160).copy(temperature = 0.1f)) { text.append(it) }
        if (stopped.get()) return conversation
        val updated = conversation.copy(summary = text.toString().trim().take(800), summarized = upTo)
        persist(updated)
        return updated
    }

    private fun params(s: AppSettings, maxTokens: Int) =
        GenerationParams(maxTokens, s.temperature, s.topK, s.topP, s.repetitionPenalty)

    private fun finish(conversation: Conversation, text: String, sources: List<Source>, note: String?, speed: Float) {
        if (text.isNotBlank()) {
            val reply = Message(role = Role.ASSISTANT, text = text.trim(), time = now(), sources = sources, note = note, tokensPerSecond = speed)
            persist(conversation.copy(messages = conversation.messages + reply, updated = now()))
        } else if (!stopped.get()) {
            _state.update { it.copy(error = "The model returned an empty answer. Try Regenerate.") }
        }
        _state.update { it.copy(status = ChatStatus.IDLE, streaming = "") }
    }

    private fun persist(conversation: Conversation) {
        store.save(conversation)
        val all = store.list()
        _state.update { it.copy(current = conversation, conversations = all) }
    }
}
