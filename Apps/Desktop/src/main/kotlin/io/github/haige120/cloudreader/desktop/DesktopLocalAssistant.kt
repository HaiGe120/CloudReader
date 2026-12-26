package io.github.haige120.cloudreader.desktop

import io.github.haige120.cloudreader.core.assistant.AIProfile
import io.github.haige120.cloudreader.core.assistant.RemoteAssistant
import io.github.haige120.cloudreader.core.model.ChatMessage
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/** A user-provided, OpenAI-compatible server on this computer. No remote profile secrets or proxy. */
internal data class LocalModel(val model: String, val port: Int, val localOnly: Boolean) {
    init {
        require(model.isNotBlank()) { "Enter the installed local model ID." }
        require(port in 1..65535) { "Enter a local port between 1 and 65535." }
    }
    fun profile() = AIProfile("Local model", "openAIChatCompletions", "http://127.0.0.1:$port/v1/chat/completions", model)

    companion object {
        fun from(get: (String) -> String): LocalModel? {
            val mode = get("ai.localMode")
            if (mode != "only" && mode != "fallback") return null
            return LocalModel(get("ai.localModel").trim(), get("ai.localPort").trim().ifEmpty { "11434" }.toIntOrNull() ?: 0,
                localOnly = mode == "only")
        }
    }
}

private val loopbackClient = OkHttpClient.Builder()
    .proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
    .readTimeout(120, TimeUnit.SECONDS)
    .addInterceptor { chain ->
        val request = chain.request()
        check(request.url.host == "127.0.0.1")
        chain.proceed(request.newBuilder().removeHeader("Authorization").build())
    }.build()

internal suspend fun desktopAnswer(
    profile: AIProfile, settings: DesktopSettings, secrets: DesktopSecrets, messages: List<ChatMessage>,
    title: String? = null, selection: String? = null, nearby: String? = null,
): String {
    val local = LocalModel.from { settings.get(it) }
    if (local?.localOnly != true) {
        try {
            return desktopAssistant(profile, settings, secrets).ask(profile, messages, title, selection, nearby)
        } catch (failure: java.io.IOException) {
            // Only a failure to establish a connection is eligible. Never repeat a request after a response or timeout.
            if (local == null || (failure !is UnknownHostException && failure !is ConnectException && failure !is NoRouteToHostException)) {
                throw failure
            }
        }
    }
    checkNotNull(local)
    val assistant = RemoteAssistant({ "local" }, loopbackClient)
    return try {
        assistant.ask(local.profile(), messages, title, selection, nearby)
    } catch (failure: ConnectException) {
        throw IllegalStateException("Start your local model server on port ${local.port} and try again.", failure)
    }
}
