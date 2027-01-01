package io.github.haige120.cloudreader

import io.github.haige120.cloudreader.ai.origin
import io.github.haige120.cloudreader.ai.AIProfile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import io.github.haige120.cloudreader.sync.GoogleOAuthConfiguration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

data class SettingsUiState(
    val selectedProviders: Set<String> = emptySet(),
    val folderName: String = "",
    val googleClientId: String = "",
    val googleClientSecret: String = "",
    val googleSavedClientId: String = "",
    val googleSecretSaved: Boolean = false,
    val googleUseCustomCredentials: Boolean = false,
    val googleCredentialsSaving: Boolean = false,
    val googleCredentialsSavedRevision: Int = 0,
    val dropboxKey: String = "",
    val pcloudKey: String = "",
    val webdavUrl: String = "",
    val webdavUser: String = "",
    val webdavPassword: String = "",
    val sftpHost: String = "",
    val sftpPort: String = "22",
    val sftpUser: String = "",
    val sftpPassword: String = "",
    val sftpDirectory: String = "CloudReader",
    val sftpKey: String = "",
    val aiName: String = "My AI",
    val aiProtocol: String = "openAIResponses",
    val aiModel: String = "",
    val aiEndpoint: String = "",
    val aiKey: String = "",
    val message: String? = null,
)

enum class SettingsField {
    GOOGLE_CLIENT_ID, GOOGLE_CLIENT_SECRET, DROPBOX_KEY, PCLOUD_KEY, WEBDAV_URL, WEBDAV_USER, WEBDAV_PASSWORD,
    SFTP_HOST, SFTP_PORT, SFTP_USER, SFTP_PASSWORD, SFTP_DIRECTORY, SFTP_KEY,
    AI_NAME, AI_PROTOCOL, AI_MODEL, AI_ENDPOINT, AI_KEY,
}

interface SettingsStore {
    val selectedProviders: Flow<Set<String>>
    val folderName: Flow<String>
    suspend fun get(key: String): String?
    fun getSecret(key: String): String?
    suspend fun set(key: String, value: String)
    fun setSecret(key: String, value: String)
    fun removeSecret(key: String)
    suspend fun selectProvider(id: String, selected: Boolean)
}

class SettingsViewModel(
    private val store: SettingsStore,
    private val stateScope: CoroutineScope? = null,
) : ViewModel() {
    private val mutableState = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = mutableState.asStateFlow()
    private val scope get() = stateScope ?: viewModelScope

    init {
        scope.launch {
            store.selectedProviders.collect { providers -> mutableState.value = mutableState.value.copy(selectedProviders = providers.toSet()) }
        }
        scope.launch {
            store.folderName.collect { folder -> mutableState.value = mutableState.value.copy(folderName = folder) }
        }
        scope.launch {
            val savedGoogleClientId = store.get("googleDrive.clientID").orEmpty()
            mutableState.value = mutableState.value.copy(
                googleClientId = savedGoogleClientId,
                googleSavedClientId = savedGoogleClientId,
                googleSecretSaved = !store.getSecret("googleDrive.clientSecret").isNullOrBlank(),
                googleUseCustomCredentials = GoogleOAuthConfiguration.useCustomCredentials(store.get("googleDrive.useCustomCredentials"), savedGoogleClientId),
                dropboxKey = store.get("dropbox.appKey").orEmpty(),
                pcloudKey = store.get("pcloud.appKey").orEmpty(),
                webdavUrl = store.get("webdav.url").orEmpty(),
                webdavUser = store.getSecret("webdav.username").orEmpty(),
                sftpHost = store.getSecret("sftp.host").orEmpty(),
                sftpPort = store.getSecret("sftp.port") ?: "22",
                sftpUser = store.getSecret("sftp.username").orEmpty(),
                sftpDirectory = store.getSecret("sftp.directory") ?: "CloudReader",
                sftpKey = store.getSecret("sftp.hostKey").orEmpty(),
                aiName = store.get("ai.name") ?: "My AI",
                aiProtocol = store.get("ai.protocol") ?: "openAIResponses",
                aiModel = store.get("ai.model").orEmpty(),
                aiEndpoint = store.get("ai.endpoint").orEmpty(),
            )
        }
    }

    fun update(field: SettingsField, value: String) {
        mutableState.value = when (field) {
            SettingsField.GOOGLE_CLIENT_ID -> mutableState.value.copy(googleClientId = value)
            SettingsField.GOOGLE_CLIENT_SECRET -> mutableState.value.copy(googleClientSecret = value)
            SettingsField.DROPBOX_KEY -> mutableState.value.copy(dropboxKey = value)
            SettingsField.PCLOUD_KEY -> mutableState.value.copy(pcloudKey = value)
            SettingsField.WEBDAV_URL -> mutableState.value.copy(webdavUrl = value)
            SettingsField.WEBDAV_USER -> mutableState.value.copy(webdavUser = value)
            SettingsField.WEBDAV_PASSWORD -> mutableState.value.copy(webdavPassword = value)
            SettingsField.SFTP_HOST -> mutableState.value.copy(sftpHost = value)
            SettingsField.SFTP_PORT -> mutableState.value.copy(sftpPort = value)
            SettingsField.SFTP_USER -> mutableState.value.copy(sftpUser = value)
            SettingsField.SFTP_PASSWORD -> mutableState.value.copy(sftpPassword = value)
            SettingsField.SFTP_DIRECTORY -> mutableState.value.copy(sftpDirectory = value)
            SettingsField.SFTP_KEY -> mutableState.value.copy(sftpKey = value)
            SettingsField.AI_NAME -> mutableState.value.copy(aiName = value)
            SettingsField.AI_PROTOCOL -> mutableState.value.copy(aiProtocol = value)
            SettingsField.AI_MODEL -> mutableState.value.copy(aiModel = value)
            SettingsField.AI_ENDPOINT -> mutableState.value.copy(aiEndpoint = value)
            SettingsField.AI_KEY -> mutableState.value.copy(aiKey = value)
        }
    }

    /** Look up connection presence only. Never put provider tokens in UI state. */
    internal suspend fun configuredProviders(): Set<String> = buildSet {
        if (!store.getSecret("googleDrive.accessToken").isNullOrBlank() ||
            !store.getSecret("googleDrive.refreshToken").isNullOrBlank()) add("googleDrive")
        if (!store.getSecret("dropbox.accessToken").isNullOrBlank() ||
            !store.getSecret("dropbox.refreshToken").isNullOrBlank()) add("dropbox")
        if (!store.getSecret("pcloud.accessToken").isNullOrBlank()) add("pCloud")
        if (store.get("webdav.url")?.startsWith("https://") == true) add("webDAV")
        if (!store.getSecret("sftp.host").isNullOrBlank() && !store.getSecret("sftp.hostKey").isNullOrBlank()) add("sftp")
    }

    fun selectProvider(id: String, selected: Boolean) = scope.launch { store.selectProvider(id, selected) }

    fun setCustomGoogleCredentials(enabled: Boolean) {
        if (state.value.googleCredentialsSaving || state.value.googleUseCustomCredentials == enabled) return
        mutableState.value = state.value.copy(googleCredentialsSaving = true)
        scope.launch {
            try {
                store.set("googleDrive.useCustomCredentials", enabled.toString())
                // An intentional mode change requires fresh consent, never a library reset.
                listOf("googleDrive.accessToken", "googleDrive.expiresAt", "googleDrive.refreshToken", "googleDrive.refreshTokenClientID", "googleDrive.accessTokenGrant").forEach(store::removeSecret)
                store.selectProvider("googleDrive", false)
                mutableState.value = mutableState.value.copy(
                    googleUseCustomCredentials = enabled,
                    googleCredentialsSavedRevision = state.value.googleCredentialsSavedRevision + 1,
                    message = if (enabled) "Custom Google setup selected. Save your app credentials, then Connect." else "Standard Google connection selected. Tap Connect; no client ID or secret is needed.",
                )
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableState.value = mutableState.value.copy(message = "Could not change Google connection mode. Check settings and reconnect.")
            } finally {
                mutableState.value = mutableState.value.copy(googleCredentialsSaving = false)
            }
        }
    }

    fun saveGoogleCredentials() {
        val submitted = state.value
        if (submitted.googleCredentialsSaving) return
        mutableState.value = submitted.copy(googleCredentialsSaving = true)
        scope.launch {
            try {
                val clientId = submitted.googleClientId.trim()
                val enteredSecret = submitted.googleClientSecret.trim()
                val previousClientId = store.get("googleDrive.clientID").orEmpty().trim()
                val savedSecret = store.getSecret("googleDrive.clientSecret")
                if (clientId.isBlank()) {
                    require(enteredSecret.isBlank()) { "Enter a Google OAuth client ID with the secret, or clear both fields to use built-in Google sign-in." }
                } else {
                    require(clientId.length > ".apps.googleusercontent.com".length && clientId.endsWith(".apps.googleusercontent.com") && clientId.none(Char::isWhitespace)) {
                        "Enter a Google OAuth client ID ending in .apps.googleusercontent.com."
                    }
                    require(enteredSecret.isNotBlank() || (clientId == previousClientId && !savedSecret.isNullOrBlank())) {
                        "Enter the matching Web application client secret for this Google client ID."
                    }
                }
                val secret = if (clientId.isBlank()) null else enteredSecret.ifBlank { savedSecret }
                val changed = clientId != previousClientId || secret != savedSecret
                if (secret == null) store.removeSecret("googleDrive.clientSecret")
                else if (enteredSecret.isNotBlank()) store.setSecret("googleDrive.clientSecret", secret)
                try {
                    store.set("googleDrive.clientID", clientId)
                } catch (error: Exception) {
                    // The vault and preferences are separate stores; keep the previous pair usable if the ID write fails.
                    if (secret != savedSecret) {
                        if (savedSecret == null) store.removeSecret("googleDrive.clientSecret")
                        else store.setSecret("googleDrive.clientSecret", savedSecret)
                    }
                    throw error
                }
                if (changed) {
                    listOf("googleDrive.accessToken", "googleDrive.expiresAt", "googleDrive.refreshToken", "googleDrive.refreshTokenClientID", "googleDrive.accessTokenGrant").forEach(store::removeSecret)
                    store.selectProvider("googleDrive", false)
                }
                val current = mutableState.value
                mutableState.value = current.copy(
                    googleClientId = if (current.googleClientId == submitted.googleClientId) clientId else current.googleClientId,
                    googleClientSecret = if (current.googleClientSecret == submitted.googleClientSecret) "" else current.googleClientSecret,
                    googleSavedClientId = clientId,
                    googleSecretSaved = !secret.isNullOrBlank(),
                    googleCredentialsSavedRevision = current.googleCredentialsSavedRevision + 1,
                    message = "Google app credentials saved. Tap Connect to sign in.",
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.value = mutableState.value.copy(message = error.localizedMessage ?: "Google app credentials could not be saved")
            } finally {
                mutableState.value = mutableState.value.copy(googleCredentialsSaving = false)
            }
        }
    }

    fun saveProviderIDs() = runAction("Provider app identifiers saved") {
        store.set("dropbox.appKey", state.value.dropboxKey)
        store.set("pcloud.appKey", state.value.pcloudKey)
    }

    fun saveWebDav() = runAction("WebDAV connection saved and selected") {
        val s = state.value
        require(s.webdavUrl.startsWith("https://")) { "WebDAV needs an HTTPS URL." }
        store.set("webdav.url", s.webdavUrl.trimEnd('/'))
        store.setSecret("webdav.username", s.webdavUser)
        if (s.webdavPassword.isNotBlank() || store.getSecret("webdav.password") == null) {
            store.setSecret("webdav.password", s.webdavPassword)
        }
        store.selectProvider("webDAV", true)
    }

    fun saveSftp() = runAction("SFTP details saved and selected") {
        val s = state.value
        require(s.sftpKey.trim().split(Regex("\\s+")).size >= 2) { "Enter the server host public key to pin." }
        store.setSecret("sftp.host", s.sftpHost)
        store.setSecret("sftp.port", s.sftpPort)
        store.setSecret("sftp.username", s.sftpUser)
        if (s.sftpPassword.isNotBlank() || store.getSecret("sftp.password") == null) {
            store.setSecret("sftp.password", s.sftpPassword)
        }
        store.setSecret("sftp.directory", s.sftpDirectory.trim('/'))
        store.setSecret("sftp.hostKey", s.sftpKey.trim())
        store.selectProvider("sftp", true)
    }

    fun saveAi() = runAction("AI profile saved") { writeAi(state.value) }

    private suspend fun writeAi(s: SettingsUiState, replacingKey: Boolean = false) {
        require(s.aiModel.isNotBlank()) { "Add a model ID." }
        if (s.aiEndpoint.isNotBlank()) require(s.aiEndpoint.startsWith("https://")) { "AI endpoints must use HTTPS." }
        val origin = AIProfile(protocol = s.aiProtocol, endpoint = s.aiEndpoint.trim()).origin()
        val previousOrigin = savedProfile().origin()
        val existing = io.github.haige120.cloudreader.ai.boundKey(store.getSecret("ai.apiKey"), previousOrigin, origin)
        val key = s.aiKey.trim().ifBlank { if (replacingKey) null else existing }
        if (key == null) store.removeSecret("ai.apiKey")
        else store.setSecret("ai.apiKey", io.github.haige120.cloudreader.ai.encodeKey(key, origin))
        store.set("ai.name", s.aiName.ifBlank { "My AI" })
        store.set("ai.protocol", s.aiProtocol)
        store.set("ai.model", s.aiModel.trim())
        store.set("ai.endpoint", s.aiEndpoint.trim())
    }

    private suspend fun savedProfile() = AIProfile(
        name = store.get("ai.name") ?: "My AI", protocol = store.get("ai.protocol") ?: "openAIResponses",
        endpoint = store.get("ai.endpoint").orEmpty(), model = store.get("ai.model").orEmpty(),
        webSearch = store.get("ai.webSearch").toBoolean()
    )

    internal suspend fun exportAi(): AiSettingsCopy {
        val saved = savedProfile()
        require(saved.model.isNotBlank()) { "Save your AI profile first." }
        val key = io.github.haige120.cloudreader.ai.boundKey(store.getSecret("ai.apiKey"), saved.origin(), saved.origin())
        return AiSettingsCopy(name = saved.name, protocol = saved.protocol, endpoint = saved.endpoint, model = saved.model,
            webSearch = saved.webSearch, offlineFallback = store.get("ai.offlineFallback") != "false", apiKey = key)
    }

    internal suspend fun importAi(copy: AiSettingsCopy) {
        require(copy.version == 1 && copy.protocol in setOf("openAIResponses", "openAIChatCompletions", "anthropicMessages")) {
            "This password manager entry is not a supported CloudReader AI profile."
        }
        val next = state.value.copy(aiName = copy.name, aiProtocol = copy.protocol, aiEndpoint = copy.endpoint,
            aiModel = copy.model, aiKey = copy.apiKey.orEmpty())
        writeAi(next, replacingKey = true)
        store.set("ai.webSearch", copy.webSearch.toString())
        store.set("ai.offlineFallback", copy.offlineFallback.toString())
        mutableState.value = state.value.copy(aiName = next.aiName, aiProtocol = next.aiProtocol, aiEndpoint = next.aiEndpoint,
            aiModel = next.aiModel, aiKey = "", message = "AI settings restored")
    }

    fun removeAiKey() = runAction("AI key removed") { store.removeSecret("ai.apiKey") }

    fun consumeMessage() { mutableState.value = mutableState.value.copy(message = null) }

    private fun runAction(success: String, action: suspend () -> Unit) = scope.launch {
        runCatching { action() }
            .onSuccess {
                mutableState.value = mutableState.value.copy(
                    message = success,
                    webdavPassword = if (success.startsWith("WebDAV")) "" else mutableState.value.webdavPassword,
                    sftpPassword = if (success.startsWith("SFTP")) "" else mutableState.value.sftpPassword,
                    aiKey = if (success.startsWith("AI")) "" else mutableState.value.aiKey,
                )
            }
            .onFailure { mutableState.value = mutableState.value.copy(message = it.localizedMessage ?: "Settings could not be saved") }
    }

    companion object {
        fun factory(app: CloudReaderApp): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                require(SettingsViewModel::class.java.isAssignableFrom(modelClass))
                val prefs = app.preferences
                val vault = app.vault
                return SettingsViewModel(object : SettingsStore {
                    override val selectedProviders = prefs.selectedProviders
                    override val folderName = prefs.observe("folder.treeUri", "")
                    override suspend fun get(key: String) = prefs.get(key)
                    override fun getSecret(key: String) = vault.get(key)
                    override suspend fun set(key: String, value: String) = prefs.set(key, value)
                    override fun setSecret(key: String, value: String) = vault.put(key, value)
                    override fun removeSecret(key: String) = vault.remove(key)
                    override suspend fun selectProvider(id: String, selected: Boolean) = prefs.selectProvider(id, selected)
                }) as T
            }
        }
    }
}
