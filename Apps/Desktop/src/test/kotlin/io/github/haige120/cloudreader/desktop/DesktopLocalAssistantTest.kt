package io.github.haige120.cloudreader.desktop

import com.sun.net.httpserver.HttpServer
import io.github.haige120.cloudreader.core.assistant.AIProfile
import io.github.haige120.cloudreader.core.model.ChatMessage
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DesktopLocalAssistantTest {
    @Rule @JvmField val folder = TemporaryFolder()

    @Test fun requiresOptInAndAValidPort() {
        assertNull(LocalModel.from { "" })
        for (port in listOf("0", "65536", "host:9999")) {
            assertThrows(IllegalArgumentException::class.java) {
                LocalModel.from { if (it == "ai.localPort") port else "only" }
            }
        }
        val model = LocalModel("test-model", 1234, false)
        assertEquals("http://127.0.0.1:1234/v1/chat/completions", model.profile().endpoint)
        assertFalse(model.profile().webSearch)
    }

    @Test fun localChatUsesNoProviderKeyOrWebSearchAndHonorsTheChosenModel() = runBlocking {
        val recorded = AtomicReference<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { request ->
            recorded.set(request.requestHeaders.getFirst("Authorization").orEmpty() + request.requestBody.reader().readText())
            val payload = """{"choices":[{"message":{"content":"A local answer"}}]}""".toByteArray()
            request.sendResponseHeaders(200, payload.size.toLong())
            request.responseBody.use { it.write(payload) }
        }
        server.start()
        try {
            val root = folder.root.toPath()
            val settings = DesktopSettings(root.resolve("isolated.properties"))
            settings.save(mapOf("ai.localMode" to "only", "ai.localModel" to "fixture-model",
                "ai.localPort" to server.address.port.toString()))
            val answer = desktopAnswer(AIProfile(webSearch = true), settings, DesktopSecrets(root, settings),
                listOf(ChatMessage("1", "user", "A question", 1.0)))
            assertEquals("A local answer", answer)
            assertTrue(recorded.get().startsWith("{"))
            assertTrue(recorded.get().contains("fixture-model"))
            assertFalse(recorded.get().contains("web_search"))
        } finally { server.stop(0) }
    }
}
