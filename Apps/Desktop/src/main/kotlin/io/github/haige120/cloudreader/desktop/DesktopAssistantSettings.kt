package io.github.haige120.cloudreader.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.haige120.cloudreader.core.assistant.AIProfile
import io.github.haige120.cloudreader.core.assistant.RemoteAssistant
import io.github.haige120.cloudreader.core.assistant.providerEndpoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

internal fun DesktopSettings.assistantLabel(): String {
    val remote = profile().let { "${it.name} · ${it.model.ifBlank { "Set up a model in Settings" }}" }
    return when (get("ai.localMode")) {
        "only" -> "Local · ${get("ai.localModel")}"
        "fallback" -> "$remote · Local fallback enabled"
        else -> remote
    }
}

internal fun AIProfile.desktopOrigin(): String {
    val url = providerEndpoint(this).toHttpUrl()
    require(url.username.isEmpty() && url.password.isEmpty()) { "Use an endpoint without embedded credentials." }
    return "${url.scheme}://${url.host}:${url.port}"
}

private val assistantClient = OkHttpClient.Builder().followRedirects(false).build()
internal fun desktopAssistant(profile: AIProfile, settings: DesktopSettings, secrets: DesktopSecrets, enteredKey: String = ""): RemoteAssistant {
    val origin = profile.desktopOrigin()
    val key = enteredKey.trim().ifEmpty { savedDesktopKey(origin, settings, secrets::read) }
    return RemoteAssistant({ key }, assistantClient)
}

internal fun savedDesktopKey(origin: String, settings: DesktopSettings, read: (String) -> String?): String? {
    read(originKey(origin))?.let { return it }
    val legacyOrigin = settings.get("ai.legacyKeyOrigin").ifEmpty {
        runCatching { settings.profile().desktopOrigin() }.getOrDefault("invalid")
    }
    return if (origin == legacyOrigin) read("ai.apiKey") else null
}

internal fun originKey(origin: String) = "ai.apiKey." + digest(origin.toByteArray())

@Composable
internal fun DesktopModelPicker(profile: AIProfile, enteredKey: String, settings: DesktopSettings, secrets: DesktopSecrets,
    onChoose: (String) -> Unit, onDismiss: () -> Unit) {
    var models by remember { mutableStateOf<List<String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        try {
            models = withContext(Dispatchers.IO) { desktopAssistant(profile, settings, secrets, enteredKey).models(profile) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "Could not load models."
        }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Choose a model") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(query, { query = it }, label = { Text("Search models") }, singleLine = true)
            val choices = models?.filter { it.contains(query.trim(), ignoreCase = true) }
            when {
                error != null -> Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                choices == null -> CircularProgressIndicator()
                choices.isEmpty() -> Text("No matching models")
                else -> LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(choices, key = { it }) { model -> TextButton(onClick = { onChoose(model) }) { Text(model) } }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } })
}

@Composable
internal fun DesktopWordTranslation(word: String, settings: DesktopSettings, secrets: DesktopSecrets, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val valid = word.length in 1..120 && word.matches(Regex("""[\p{L}\p{M}]+(?:[-'’][\p{L}\p{M}]+)*"""))
    var language by remember { mutableStateOf(translationTarget(settings.get(TRANSLATION_LANGUAGE))) }
    var answer by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Translate word") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!valid) Text("Select one word in the book, then choose Translate.")
            else {
                Text(word, style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(language, { language = it; answer = null; error = null }, enabled = !busy,
                    label = { Text("Translate into") }, singleLine = true)
                Text("Translate this word using ${settings.assistantLabel()}.", style = MaterialTheme.typography.bodySmall)
                answer?.let { androidx.compose.foundation.text.selection.SelectionContainer { Text(it) } }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (busy) CircularProgressIndicator()
            }
        }
    }, confirmButton = {
        if (valid) Button(enabled = !busy && language.isNotBlank(), onClick = {
            busy = true
            error = null
            scope.launch {
                try {
                    val target = language.trim()
                    if (target != translationTarget(settings.get(TRANSLATION_LANGUAGE))) withContext(Dispatchers.IO) {
                        settings.save(mapOf(TRANSLATION_LANGUAGE to target))
                    }
                    answer = translateDesktopWord(settings, secrets, word, target)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error = failure.message ?: "Translation failed."
                } finally {
                    busy = false
                }
            }
        }) { Text("Translate") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } })
}

@Composable
internal fun DesktopTranslationSettings(values: Map<String, String>, edit: (String, String) -> Unit) {
    val enabled = values[TRANSLATE_WORDS].toBoolean()
    val language = values[TRANSLATION_LANGUAGE].orEmpty()
    var choosing by remember { mutableStateOf(false) }
    Text("Reading", style = MaterialTheme.typography.titleMedium)
    Row(Modifier.fillMaxWidth().toggleable(enabled, role = Role.Switch) { edit(TRANSLATE_WORDS, it.toString()) },
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text("Translate selected English words", Modifier.weight(1f))
        Switch(enabled, null)
    }
    val destination = if (values["ai.localMode"] == "only") {
        "When enabled, translations use your local model."
    } else {
        "When enabled, each selected English word goes to your remote AI provider. Choose Local only under On-device AI to keep words on this computer."
    }
    Text("$destination Only the word and target language are shared. Web search stays off. Choose Save settings below to apply changes.",
        style = MaterialTheme.typography.bodySmall)
    if (enabled) {
        fun label(target: String) = target.ifBlank { "Automatic (${translationTarget("")})" }
        TextButton(onClick = { choosing = true }) { Text("Translate to · " + label(language)) }
        if (choosing) {
            var query by remember { mutableStateOf("") }
            val languages = remember {
                val names = java.util.Locale.getISOLanguages().map {
                    java.util.Locale.forLanguageTag(it).getDisplayLanguage(java.util.Locale.ENGLISH)
                }.filterNot { it == "English" || it == "Chinese" }
                listOf("") + (names + listOf("Simplified Chinese", "Traditional Chinese", language))
                    .filter(String::isNotBlank).distinct().sorted()
            }
            AlertDialog(onDismissRequest = { choosing = false }, title = { Text("Translate to") }, text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(query, { query = it }, label = { Text("Search languages") }, singleLine = true)
                    val choices = languages.filter { label(it).contains(query.trim(), ignoreCase = true) }
                    if (choices.isEmpty()) Text("No matching languages")
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(choices, key = { it }) { target ->
                            TextButton(onClick = { edit(TRANSLATION_LANGUAGE, target); choosing = false }) {
                                Text(if (target == language) "✓ " + label(target) else label(target))
                            }
                        }
                    }
                }
            }, confirmButton = { TextButton(onClick = { choosing = false }) { Text("Close") } })
        }
    }
}
