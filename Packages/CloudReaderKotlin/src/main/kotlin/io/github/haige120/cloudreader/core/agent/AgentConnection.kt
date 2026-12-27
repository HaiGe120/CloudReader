package io.github.haige120.cloudreader.core.agent

import java.net.URI
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.*

enum class AgentState { OFF, CONNECTING, READING, CONTROL, INVALID, DISCONNECTED }

/** Settings and callbacks run on the UI scope. Never persist or log a pairing credential. */
class AgentConnection(private val scope: CoroutineScope, private val library: AgentLibrary) {
    private val mutableState = MutableStateFlow(AgentState.OFF)
    val state: StateFlow<AgentState> = mutableState
    private var socket: WebSocket? = null
    private var operation: Job? = null

    fun disconnect() {
        val previous = socket
        socket = null
        operation?.cancel()
        operation = null
        previous?.cancel()
        mutableState.value = AgentState.OFF
    }

    fun connect(url: String, token: String, allowControl: Boolean) {
        disconnect()
        val request = try {
            val uri = URI(url)
            require(uri.rawPath == "/reader" && uri.host != null && uri.rawQuery == null &&
                uri.rawFragment == null && uri.rawUserInfo == null &&
                (uri.scheme == "wss" || uri.scheme == "ws" && uri.host == "127.0.0.1"))
            require(token.matches(Regex("[A-Za-z0-9_-]{43}")))
            Request.Builder().url(url).header("Authorization", "Bearer $token").build()
        } catch (_: Exception) {
            mutableState.value = AgentState.INVALID
            return
        }
        mutableState.value = AgentState.CONNECTING
        val protocol = AgentProtocol(library, allowControl)
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                scope.launch {
                    if (socket === webSocket) mutableState.value =
                        if (allowControl) AgentState.CONTROL else AgentState.READING
                }
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                scope.launch {
                    if (socket !== webSocket) return@launch
                    // The companion serializes tool calls. Never queue writes after a disconnect.
                    if (text.length > 8192 || operation?.isActive == true) {
                        webSocket.cancel()
                        return@launch
                    }
                    operation = scope.launch {
                        val reply = protocol.handle(text)
                        if (socket === webSocket) webSocket.send(reply)
                    }
                }
            }
            private fun ended(webSocket: WebSocket) {
                scope.launch {
                    if (socket === webSocket) {
                        disconnect()
                        mutableState.value = AgentState.DISCONNECTED
                    }
                }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = ended(webSocket)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = ended(webSocket)
        })
    }

    private companion object {
        val client by lazy {
            OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false).pingInterval(20, TimeUnit.SECONDS).build()
        }
    }
}
