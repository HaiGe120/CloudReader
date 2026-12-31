package io.github.haige120.cloudreader.core.application

import io.github.haige120.cloudreader.core.model.BookRecord
import io.github.haige120.cloudreader.core.model.canonicalUUID
import io.github.haige120.cloudreader.core.reader.BookEdition
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Device-only provenance for the single v1 book timestamp. No paths or extra
 * fields enter the manifest. A page turn invalidates the entry by revision.
 */
class BookMetadataEdits(
    private val directory: File,
    private val readEdition: (File) -> BookEdition = { BookEdition.read(it) },
    private val source: (BookRecord) -> File?,
) {
    // A replacement may keep the same record revision and even the same byte length and mtime.
    // Reuse the inexpensive file identity used by the device-only passage locator.
    private fun edition(book: BookRecord) = runCatching { source(book)?.let { readEdition(it).token } }.getOrNull()

    @Serializable
    private data class Edit(
        val revision: Double,
        val positionRevision: Double,
        val edition: String? = null,
        val renamed: Boolean = false,
        val favoriteChanged: Boolean = false,
        val published: Map<String, Double> = emptyMap(),
    )

    private fun path(id: String) = File(directory, canonicalUUID(id) + ".json")

    private fun read(book: BookRecord): Edit? {
        val file = path(book.id)
        if (!file.exists()) return null
        return Json.decodeFromString<Edit>(file.readText()).takeIf {
            it.revision == book.modifiedAt && it.edition != null && it.edition == edition(book)
        }
    }

    private fun save(id: String, edit: Edit) {
        directory.mkdirs()
        val stage = File.createTempFile("edit-", ".tmp", directory)
        try {
            FileOutputStream(stage).use { it.write(Json.encodeToString(edit).toByteArray()); it.fd.sync() }
            Files.move(stage.toPath(), path(id).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { stage.delete() }
    }

    // Serialize this operation and the host's durable book write with other metadata edits.
    fun edit(book: BookRecord, title: String = book.title, favorite: Boolean = book.isBookmarked, now: Double): BookRecord {
        if (title == book.title && favorite == book.isBookmarked) return book
        val prior = read(book) ?: Edit(book.modifiedAt, book.modifiedAt, edition(book))
        val revision = nextBookRevision(book.modifiedAt, now)
        save(book.id, prior.copy(revision = revision, renamed = prior.renamed || title != book.title,
            favoriteChanged = prior.favoriteChanged || favorite != book.isBookmarked))
        return book.copy(title = title, isBookmarked = favorite, modifiedAt = revision)
    }

    /** Only call for a single, surviving remote record with the same verified content hash. */
    fun reconcile(local: BookRecord, remote: BookRecord, now: Double): BookRecord {
        if (!local.id.equals(remote.id, true) || local.format != remote.format || local.modifiedAt <= remote.modifiedAt) return local
        val edit = read(local) ?: return local
        if (remote.modifiedAt <= edit.positionRevision || remote.modifiedAt in edit.published.values) return local
        val next = local.copy(
            progress = remote.progress,
            localLocation = local.localLocation.takeIf { local.progress == remote.progress },
            title = if (edit.renamed) local.title else remote.title,
            isBookmarked = if (edit.favoriteChanged) local.isBookmarked else remote.isBookmarked,
            lastOpenedAt = latestOpen(local.lastOpenedAt, remote.lastOpenedAt),
        )
        val revision = if (next == local) local.modifiedAt else nextBookRevision(local.modifiedAt, now)
        save(local.id, edit.copy(positionRevision = remote.modifiedAt, revision = revision))
        return next.copy(modifiedAt = revision)
    }

    fun published(book: BookRecord, destination: String) {
        val edit = read(book) ?: return
        if (edit.published[destination] != book.modifiedAt) {
            save(book.id, edit.copy(published = edit.published + (destination to book.modifiedAt)))
        }
    }

    fun forget(id: String) { path(id).delete() }
}

fun latestOpen(a: Double?, b: Double?): Double? = if (a == null) b else if (b == null) a else maxOf(a, b)

/** Filter only at the journal boundary. Keep the portable v1 merge and all genuine conflicts intact. */
fun recoveryConflicts(candidates: List<JsonObject>): List<JsonObject> {
    val routine = candidates.filter { it["book"] is JsonObject && it["sha256"] != null }
        .groupBy { (it["book"] as JsonObject)["id"] }
        .filter { (id, pair) ->
            if (id == null || pair.size != 2 || pair[0] - "book" != pair[1] - "book") return@filter false
            val a = pair[0]["book"] as JsonObject
            val b = pair[1]["book"] as JsonObject
            val fields = setOf("fileName", "lastOpenedAt", "modifiedAt", "progress")
            (a["modifiedAt"] != b["modifiedAt"] || a["progress"] == b["progress"]) && a - fields == b - fields
        }.values.flatten().toSet()
    return candidates.filterNot { it in routine }
}
