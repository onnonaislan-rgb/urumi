package com.urumi.core.research

/** Simple, predictable rules deciding whether a message needs the internet. */
object ResearchDecider {
    enum class Kind { NONE, GENERAL, CURRENT, TECHNICAL }

    private val GREETING = Regex("""(?i)^\W*(hi|hii+|hello|hey|yo|bro|thanks|thank you|ok|okay|bye|good (morning|night|evening|afternoon)|how are you|what'?s up|assalamu alaikum)\b[\w\s!?.]{0,15}$""")
    private val PERSONAL = Regex("""(?i)\b(my name|about me|do you remember|what did i|you said|our chat|who are you|your name)\b""")
    private val SEARCH = Regex("""(?i)\b(search|look ?up|google|find online|browse|source|sources|cite)\b""")
    private val CURRENT = Regex("""(?i)\b(today|tonight|yesterday|this (week|month|year)|right now|currently|latest|newest|recent|news|price|weather|score|release(d)?( date)?|version|who won|202[4-9]|203\d)\b""")
    private val TECHNICAL = Regex("""(?i)\b(error|exception|crash(es|ed)?|stack ?trace|traceback|gradle|android|kotlin|python|javascript|typescript|css|html|compose|hugging ?face|github|api|sdk|library|docs|documentation)\b""")
    private val FACT = Regex("""(?i)^\s*(who (is|was|are)|what (is|are|was) (the )?[\p{L}]|when (is|was|did|does)|where (is|was|are)|tell me about|how (tall|old|far|big|many))\b""")
    private val WRITING = Regex("""(?i)^\s*(write|rewrite|translate|summari[sz]e|compose|draft|make me|create)\b""")

    fun decide(message: String): Kind {
        val text = message.trim()
        return when {
            text.length < 3 || GREETING.matches(text) -> Kind.NONE
            SEARCH.containsMatchIn(text) -> if (TECHNICAL.containsMatchIn(text)) Kind.TECHNICAL else Kind.CURRENT
            PERSONAL.containsMatchIn(text) || WRITING.containsMatchIn(text) -> Kind.NONE
            TECHNICAL.containsMatchIn(text) -> Kind.TECHNICAL
            CURRENT.containsMatchIn(text) -> Kind.CURRENT
            FACT.containsMatchIn(text) -> Kind.GENERAL
            else -> Kind.NONE
        }
    }

    private val EMAIL = Regex("""\S+@\S+\.\S+""")
    private val LONG_NUMBER = Regex("""\+?\d[\d\s-]{7,}\d""")
    private val SECRET = Regex("""\b[A-Za-z0-9_\-]{24,}(\.[A-Za-z0-9_\-]+)*\b""")
    private val SELF = Regex("""(?i)\b(my name is|i am from|i'm from|i live in|my password is|my address is)\b[^.!?\n]*[.!?]?""")
    private val FILLER = Regex("""(?i)^\s*((can|could) you |please |hey |urumi[, ]+|search( the (web|internet))?( for)? |look ?up |google |tell me (about )?|who (is|was|are) |what (is|are|was) (the |a |an )?)+""")

    /** Only the current message is used; emails, long numbers, keys and self-descriptions are removed. */
    fun query(message: String): String {
        var q = SELF.replace(message, " ")
        q = EMAIL.replace(q, " ")
        q = LONG_NUMBER.replace(q, " ")
        q = SECRET.replace(q, " ")
        q = q.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        q = FILLER.replace(q, "")
        return q.replace(Regex("\\s+"), " ").trim().trimEnd('?', '.', '!').take(120)
    }
}
