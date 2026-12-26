package io.github.haige120.cloudreader.core.application

import io.github.haige120.cloudreader.core.model.ChatRecord

/** Local edits must outrank the record that was read, even with clock skew. */
fun nextBookRevision(previous: Double, now: Double): Double = maxOf(now, Math.nextUp(previous))

fun conversationsFor(chats: List<ChatRecord>, bookID: String?): List<ChatRecord> =
    chats.filter { bookID == null || it.bookID.equals(bookID, ignoreCase = true) }
        .sortedWith(compareByDescending<ChatRecord> { it.modifiedAt }.thenBy { it.id })

/** Export exactly the current question, never the provider's reply or a prior book's text. */
fun shareQuestion(
    draft: String,
    active: ChatRecord?,
    includeContext: Boolean,
    title: String?,
    description: String?,
    selection: String?,
    nearby: String?,
): String {
    val question = draft.trim().ifEmpty { active?.messages?.lastOrNull { it.role == "user" }?.text.orEmpty() }
    if (!includeContext) return question
    return buildList {
        if (!title.isNullOrBlank()) add("Book: $title")
        if (!description.isNullOrBlank()) add("Brief description: $description")
        if (!selection.isNullOrBlank()) add("Selected passage:\n$selection")
        if (!nearby.isNullOrBlank()) add("Book text:\n$nearby")
        if (question.isNotEmpty()) add("Question:\n$question")
    }.joinToString("\n\n")
}
