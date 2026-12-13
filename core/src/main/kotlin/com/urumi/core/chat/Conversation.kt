package com.urumi.core.chat

import java.util.UUID

enum class Role { USER, ASSISTANT }

data class Source(val title: String = "", val url: String = "", val provider: String = "")

data class Message(
    val id: String = UUID.randomUUID().toString(),
    val role: Role = Role.USER,
    val text: String = "",
    val time: Long = 0,
    /** Non-empty only when online sources were given to the model. */
    val sources: List<Source> = emptyList(),
    /** Short status such as "offline" or "stopped". */
    val note: String? = null,
    val tokensPerSecond: Float = 0f,
)

data class Conversation(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "New chat",
    val updated: Long = 0,
    val messages: List<Message> = emptyList(),
    /** Summary of the first [summarized] messages, used once they no longer fit the context. */
    val summary: String = "",
    val summarized: Int = 0,
)
