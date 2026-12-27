package io.github.haige120.cloudreader.core.agent

/** Narrow projection of committed records. All timestamps here use Foundation seconds. */
data class AgentBook(
    val bookId: String,
    val title: String,
    val progress: Double,
    val modifiedAt: Double,
    val lastOpenedAt: Double?,
) {
    val revision: String get() = modifiedAt.toString()
}

/** Called on the connection scope (normally the UI thread). Implementations own their I/O. */
interface AgentLibrary {
    suspend fun books(): List<AgentBook>
    fun activeBookId(): String?
    suspend fun open(bookId: String): AgentBook
    suspend fun move(bookId: String, fraction: Double, expectedRevision: String): AgentBook
}

class AgentFailure(val code: String) : Exception(code)
