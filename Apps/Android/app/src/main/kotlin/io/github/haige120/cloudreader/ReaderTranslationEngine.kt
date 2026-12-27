package io.github.haige120.cloudreader

import android.content.Context
import android.os.CancellationSignal
import android.os.SystemClock
import android.view.translation.TranslationCapability
import android.view.translation.TranslationContext
import android.view.translation.TranslationManager
import android.view.translation.TranslationRequest
import android.view.translation.TranslationRequestValue
import android.view.translation.TranslationResponse
import android.view.translation.TranslationResponseValue
import android.view.translation.TranslationSpec
import android.view.translation.Translator
import androidx.activity.ComponentActivity
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import java.util.Locale
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class TranslationDownloadRequired : Exception()

/** Native Android translation where installed, with a separate, on-device ML Kit model otherwise. */
internal object ReaderTranslationEngine {
    private val probe = TranslationCapabilityProbe<TranslationCapability>()

    private fun modelTag(language: String) = if (language == TranslateLanguage.CHINESE) "zh-Hans" else language

    fun supported(): List<String> = TranslateLanguage.getAllLanguages()
        .filterNot { it == TranslateLanguage.ENGLISH }.map(::modelTag).distinct().sorted()

    suspend fun installed(context: Context): List<String> = withContext(Dispatchers.IO) {
        val system = async { capabilities(context.applicationContext).map { it.targetSpec.locale.toLanguageTag() } }
        val models = optional(1_500) {
            RemoteModelManager.getInstance().getDownloadedModels(TranslateRemoteModel::class.java)
                .await().map { modelTag(it.language) }
        }.orEmpty()
        (system.await() + models).filterNot { Locale.forLanguageTag(it).language == "en" }.distinct().sorted()
    }

    suspend fun translate(
        activity: ComponentActivity,
        word: String,
        target: String,
        allowDownload: Boolean,
        onMlKitResult: () -> Unit = {},
    ): String {
        val context = activity.applicationContext
        val result = optional(5_000) {
            val available = capabilities(context).associateBy { it.targetSpec.locale.toLanguageTag() }
            val match = matchingTarget(target, available.keys) ?: return@optional null
            nativeTranslation(context, word, available.getValue(match))
        }
        if (!result.isNullOrBlank()) return result
        val translated = withContext(Dispatchers.IO) { translateWithModel(context, word, target, allowDownload) }
        onMlKitResult()
        return translated
    }

    // A system service can be absent, disabled by policy or unable to open an advertised language pair.
    private suspend fun <T> optional(timeout: Long, block: suspend () -> T): T? = try {
        withTimeoutOrNull(timeout) { block() }
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }

    private suspend fun capabilities(context: Context): List<TranslationCapability> = probe.read {
        val manager = context.getSystemService(TranslationManager::class.java)
        val text = TranslationSpec.DATA_FORMAT_TEXT
        manager?.getOnDeviceTranslationCapabilities(text, text).orEmpty().filter {
            it.sourceSpec.locale.language == "en" && it.targetSpec.locale.language != "en" &&
                it.state == TranslationCapability.STATE_ON_DEVICE
        }
    }

    private fun script(locale: Locale): String = when {
        locale.script.isNotEmpty() -> locale.script
        locale.language != "zh" -> ""
        locale.country in setOf("TW", "HK", "MO") -> "Hant"
        else -> "Hans"
    }

    internal fun matchingTarget(target: String, installed: Collection<String>): String? {
        val desired = Locale.forLanguageTag(target)
        if (desired.language.isBlank() || desired.language == "en") return null
        return installed.firstOrNull { it.equals(target, true) } ?: installed.firstOrNull {
            val candidate = Locale.forLanguageTag(it)
            val targetScript = script(desired)
            val candidateScript = script(candidate)
            candidate.language == desired.language &&
                (candidateScript.isBlank() || targetScript.isBlank() || candidateScript == targetScript)
        }
    }

    private suspend fun nativeTranslation(context: Context, word: String, pair: TranslationCapability): String? {
        val manager = context.getSystemService(TranslationManager::class.java) ?: return null
        val spec = TranslationContext.Builder(pair.sourceSpec, pair.targetSpec).build()
        val translator = suspendCancellableCoroutine<Translator?> { pending ->
            manager.createOnDeviceTranslator(spec, context.mainExecutor) { value ->
                pending.resume(value) { _, resource, _ -> resource?.destroy() }
            }
        } ?: return null
        try {
            val request = TranslationRequest.Builder()
                .setTranslationRequestValues(listOf(TranslationRequestValue.forText(word))).build()
            return suspendCancellableCoroutine { pending ->
                val signal = CancellationSignal()
                pending.invokeOnCancellation { signal.cancel() }
                translator.translate(request, signal, context.mainExecutor) { response ->
                    if (pending.isActive && response.isFinalResponse) {
                        val value = response.translationResponseValues[0]
                        val ok = response.translationStatus == TranslationResponse.TRANSLATION_STATUS_SUCCESS &&
                            value?.statusCode == TranslationResponseValue.STATUS_SUCCESS
                        pending.resume(if (ok) value.text?.toString()?.trim() else null)
                    }
                }
            }
        } finally {
            translator.destroy()
        }
    }

    internal fun modelLanguage(target: String): String? {
        val locale = Locale.forLanguageTag(target)
        if (locale.language == "en" || (locale.language == "zh" && script(locale) != "Hans")) return null
        // ML Kit 17 expects bare language codes, even for region-specific system preferences.
        return TranslateLanguage.fromLanguageTag(locale.language)
    }

    private suspend fun translateWithModel(context: Context, word: String, target: String, allowDownload: Boolean): String {
        val language = modelLanguage(target)
            ?: error("This language is unavailable on this device. Choose another translation language.")
        val model = TranslateRemoteModel.Builder(language).build()
        val ready = optional(5_000) { RemoteModelManager.getInstance().isModelDownloaded(model).await() }
            ?: error("Couldn’t check the language model. Try again.")
        if (!ready) {
            if (!allowDownload) throw TranslationDownloadRequired()
            if (context.getSystemService(android.net.ConnectivityManager::class.java)?.activeNetwork == null) {
                error("Connect to the internet to download this language, then try again.")
            }
        }
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH).setTargetLanguage(language).build()
        val translator = Translation.getClient(options)
        try {
            if (!ready) {
                currentCoroutineContext().ensureActive()
                optional(180_000) {
                    translator.downloadModelIfNeeded().await()
                    true
                } ?: error("Couldn’t download this language. Check your connection and free space, then try again.")
            }
            return optional(15_000) { translator.translate(word).await().trim() }
                ?.takeIf { it.isNotBlank() } ?: error("Couldn’t translate this word. Try again or choose another language.")
        } finally {
            translator.close()
        }
    }
}

/**
 * The system binder call can stall for tens of seconds even after cancellation. Share one query
 * among readers, without retaining their activities, and briefly skip a missing or hung service.
 */
internal class TranslationCapabilityProbe<T>(
    private val elapsed: () -> Long = { SystemClock.elapsedRealtime() },
    private val executor: Executor = Dispatchers.IO.limitedParallelism(1).asExecutor(),
) {
    private var current: CompletableDeferred<List<T>>? = null
    @Volatile private var retryAfter = 0L

    suspend fun read(query: () -> List<T>): List<T> {
        if (elapsed() < retryAfter) return emptyList()
        val request = synchronized(this) {
            current?.takeIf { it.isActive } ?: CompletableDeferred<List<T>>().also { pending ->
                current = pending
                executor.execute {
                    val result = try { query() } catch (_: Exception) { emptyList() }
                    if (result.isEmpty()) retryAfter = elapsed() + 30_000
                    pending.complete(result)
                }
            }
        }
        return withTimeoutOrNull(1_500) { request.await() } ?: emptyList<T>().also {
            retryAfter = elapsed() + 30_000
        }
    }
}
