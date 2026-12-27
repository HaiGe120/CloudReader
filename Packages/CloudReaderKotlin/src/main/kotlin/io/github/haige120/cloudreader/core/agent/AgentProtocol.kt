package io.github.haige120.cloudreader.core.agent

import io.github.haige120.cloudreader.core.model.canonicalUUID
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

/** One request per text frame. Only this projection can leave the device. */
internal class AgentProtocol(private val library: AgentLibrary, private val allowControl: Boolean) {
    private fun invalid(): Nothing = throw AgentFailure("invalid_request")
    private fun JsonObject.string(key: String): String =
        (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalid()
    private fun JsonObject.int(key: String, default: Int): Int {
        val v = get(key) ?: return default
        return (v as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: invalid()
    }
    private fun AgentBook.json() = buildJsonObject {
        put("book_id", canonicalUUID(bookId))
        put("title", title)
        put("percent", progress.coerceIn(0.0, 1.0) * 100.0)
        put("revision", revision)
        put("last_opened", lastOpenedAt?.plus(978_307_200.0))
    }

    private suspend fun execute(request: JsonObject): JsonObject {
        val op = request.string("op")
        if (!allowControl && (op == "open_book" || op == "set_reading_position")) throw AgentFailure("read_only")
        fun target() = try { canonicalUUID(request.string("book_id")) } catch (_: IllegalArgumentException) { invalid() }
        return when (op) {
            "list_books" -> {
                val offset = request.int("offset", 0)
                val limit = request.int("limit", 50)
                if (offset < 0 || limit !in 1..100) invalid()
                val books = library.books().sortedBy { it.bookId }
                buildJsonObject {
                    put("total", books.size)
                    put("books", JsonArray(books.drop(offset).take(limit).map { it.json() }))
                }
            }
            "current_book" -> {
                val books = library.books()
                val active = library.activeBookId()
                val book = books.firstOrNull { it.bookId.equals(active, ignoreCase = true) }
                    ?: books.filter { it.lastOpenedAt != null }.maxByOrNull { it.lastOpenedAt!! }
                buildJsonObject { put("book", book?.json() ?: JsonNull) }
            }
            "get_reading_progress" -> {
                val id = target()
                val book = library.books().firstOrNull { it.bookId.equals(id, ignoreCase = true) }
                    ?: throw AgentFailure("not_found")
                buildJsonObject { put("book", book.json()) }
            }
            "open_book" -> {
                val book = library.open(target())
                buildJsonObject { put("book", book.json()); put("status", "opening") }
            }
            "set_reading_position" -> {
                val percent = (request["percent"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: invalid()
                val revision = request.string("expected_revision")
                if (percent !in 0.0..100.0 || revision.isBlank()) invalid()
                val book = library.move(target(), percent / 100.0, revision)
                buildJsonObject { put("book", book.json()); put("status", "position_saved") }
            }
            else -> invalid()
        }
    }

    suspend fun handle(text: String): String {
        var id = ""
        fun failure(code: String) = buildJsonObject { put("id", id); put("error", code) }.toString()
        return try {
            if (text.length > 8192) invalid()
            val request = Json.parseToJsonElement(text).jsonObject
            id = request.string("id").takeIf { it.length in 1..100 } ?: invalid()
            val result = execute(request)
            buildJsonObject { put("id", id); put("result", result) }.toString()
        } catch (error: CancellationException) {
            throw error
        } catch (error: AgentFailure) {
            failure(error.code)
        } catch (_: IllegalArgumentException) {
            failure("invalid_request")
        } catch (_: Exception) {
            failure("unavailable")
        }
    }
}
