package io.github.haige120.cloudreader.core.agent

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class AgentProtocolTest {
    private val id = "12345678-5678-5678-5678-0123456789AB"
    private var row = AgentBook(id, "Sample", 0.2, 25.0, 123.0)
    private var opens = 0
    private val library = object : AgentLibrary {
        override suspend fun books() = listOf(row)
        override fun activeBookId(): String? = null
        override suspend fun open(bookId: String): AgentBook { opens++; return row }
        override suspend fun move(bookId: String, fraction: Double, expectedRevision: String): AgentBook {
            if (row.revision != expectedRevision) throw AgentFailure("conflict")
            row = row.copy(progress = fraction, modifiedAt = 26.0)
            return row
        }
    }

    private fun call(op: String, write: Boolean = false, extra: String = "") = runBlocking {
        val request = """{"id":"test","op":"$op","book_id":"$id"$extra}"""
        Json.parseToJsonElement(AgentProtocol(library, write).handle(request)).jsonObject
    }

    @Test fun projectionAndPaging() {
        val data = call("list_books")["result"]!!.jsonObject["books"]!!.jsonArray.single().jsonObject
        assertEquals(setOf("book_id", "title", "percent", "last_opened", "revision"), data.keys)
        assertEquals(978307323.0, data.getValue("last_opened").jsonPrimitive.double, 0.0)
        assertEquals(data, call("current_book").getValue("result").jsonObject["book"])
        assertEquals(data, call("get_reading_progress").getValue("result").jsonObject["book"])
        assertTrue(call("list_books", extra = ""","limit":101""").containsKey("error"))
        assertEquals(0, call("list_books", extra = ""","offset":1""").getValue("result").jsonObject["books"]!!.jsonArray.size)
    }

    @Test fun permissionsAndRevisionAreEnforced() {
        val change = ""","percent":80,"expected_revision":"25.0""""
        for (op in listOf("open_book", "set_reading_position")) {
            assertEquals("read_only", call(op, extra = change).getValue("error").jsonPrimitive.content)
        }
        assertEquals(0, opens)
        assertEquals(.2, row.progress, 0.0)
        call("open_book", true)
        assertEquals(1, opens)
        assertNotNull(call("set_reading_position", true, change)["result"])
        assertEquals(.8, row.progress, 0.0)
        assertEquals("conflict", call("set_reading_position", true, change).getValue("error").jsonPrimitive.content)
    }

    @Test fun invalidCallsDoNotChangePosition() {
        for (v in listOf("101", "-0.01", "null", "true", "\"80\"", "1e999")) {
            val reply = call("set_reading_position", true, ""","expected_revision":"25.0","percent":$v""")
            assertEquals("invalid_request", reply.getValue("error").jsonPrimitive.content)
        }
        assertTrue(call("set_reading_position", true, ""","percent":70""").containsKey("error"))
        assertEquals(.2, row.progress, 0.0)
    }
}
