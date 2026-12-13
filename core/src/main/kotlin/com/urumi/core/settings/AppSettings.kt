package com.urumi.core.settings

import com.google.gson.Gson
import com.urumi.core.tts.Voices

/** Every field needs a default: Gson uses them for keys missing from older files. */
data class AppSettings(
    // AI (defaults are Liquid AI's recommended values for LFM2.5-350M)
    val temperature: Float = 0.1f,
    val topK: Int = 50,
    val topP: Float = 0.95f,
    val repetitionPenalty: Float = 1.05f,
    val maxResponseTokens: Int = 512,
    /** 0 means "choose from the RAM budget". */
    val contextSize: Int = 0,
    val ramBudgetMb: Int = 768,
    val autoMemoryManagement: Boolean = true,
    // Knowledge and internet
    val onlineResearch: Boolean = true,
    val automaticResearch: Boolean = true,
    val wikipedia: Boolean = true,
    val wikidata: Boolean = true,
    val technicalDocs: Boolean = true,
    val brave: Boolean = false,
    val language: String = "en",
    val maxResults: Int = 3,
    val researchContextChars: Int = 2400,
    // Memory
    val useMemory: Boolean = true,
    val suggestMemories: Boolean = true,
    val autoSaveMemories: Boolean = false,
    // Voice (optional, uses the vT Voice API)
    val ttsEnabled: Boolean = false,
    val ttsVoiceId: String = Voices.DEFAULT.id,
    // Appearance: system, light, dark
    val theme: String = "system",
    val accent: Int = 0,
) {
    /** Clamps values so that a damaged settings file cannot break inference. */
    fun sanitized() = copy(
        temperature = temperature.coerceIn(0f, 1.5f),
        topK = topK.coerceIn(1, 100),
        topP = topP.coerceIn(0.1f, 1f),
        repetitionPenalty = repetitionPenalty.coerceIn(1f, 1.5f),
        maxResponseTokens = maxResponseTokens.coerceIn(64, 2048),
        contextSize = if (contextSize == 0) 0 else contextSize.coerceIn(1024, 16384),
        ramBudgetMb = ramBudgetMb.coerceIn(384, 1536),
        language = language.lowercase().takeIf { it.matches(Regex("[a-z]{2,3}")) } ?: "en",
        maxResults = maxResults.coerceIn(1, 6),
        researchContextChars = researchContextChars.coerceIn(600, 6000),
        theme = theme.takeIf { it in listOf("system", "light", "dark") } ?: "system",
        accent = accent.coerceIn(0, 4),
        ttsVoiceId = Voices.byId(ttsVoiceId).id,
    )

    fun toJson(): String = Gson().toJson(this)

    companion object {
        fun fromJson(json: String?): AppSettings =
            runCatching { Gson().fromJson(json, AppSettings::class.java) }.getOrNull()?.sanitized() ?: AppSettings()
    }
}
