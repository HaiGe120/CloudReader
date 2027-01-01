package io.github.haige120.cloudreader

import android.app.Application
import io.github.haige120.cloudreader.ai.AIService
import io.github.haige120.cloudreader.data.CloudReaderDatabase
import io.github.haige120.cloudreader.data.CloudReaderPreferences
import io.github.haige120.cloudreader.data.LibraryRepository
import io.github.haige120.cloudreader.data.SecureVault
import io.github.haige120.cloudreader.sync.SyncEngine
import io.github.haige120.cloudreader.sync.SyncOutcome
import io.github.haige120.cloudreader.sync.OAuthConnector
import io.github.haige120.cloudreader.sync.SyncTrigger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import io.github.haige120.cloudreader.sync.afterInitialDistinct

class CloudReaderApp : Application() {
    internal val readingTime by lazy { AndroidReadingTime(this) }
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val sessions by lazy { ReaderSessions(applicationScope, database.libraryDao()) }
    val database by lazy { CloudReaderDatabase.get(this) }
    val library by lazy { LibraryRepository(this, database.libraryDao()) }
    val preferences by lazy { CloudReaderPreferences(this) }
    val vault by lazy { SecureVault(this) }
    val ai by lazy { AIService(vault, preferences) }
    val sync by lazy {
        SyncEngine(this, database.libraryDao(), library, preferences, vault) {
            OAuthConnector(this, preferences, vault).refreshGoogleToken()
        }
    }
    val syncRequests = MutableStateFlow(0)
    val syncOutcome = MutableStateFlow<SyncOutcome?>(null)
    val ready = CompletableDeferred<Unit>()

    internal suspend fun answer(profile: io.github.haige120.cloudreader.ai.AIProfile, chat: io.github.haige120.cloudreader.domain.ChatRecord): String {
        val title = listOfNotNull(chat.bookTitle, chat.bookDescription).joinToString(" — ").takeIf { chat.includeBookContext }
        val selected = chat.selectedText.takeIf { chat.includeBookContext }
        val nearby = chat.bookContext.takeIf { chat.includeBookContext }
        val network = getSystemService(android.net.ConnectivityManager::class.java)
        if (network.activeNetwork == null && preferences.getBool("ai.offlineFallback", true)) {
            return io.github.haige120.cloudreader.ai.answerOffline(chat.messages, title, selected, nearby)
        }
        return ai.ask(profile, chat.messages, title, selected, nearby)
    }

    /** Queue edits in gesture order even if the reader closes before DataStore finishes writing. */
    internal fun saveReadingPreferences(changes: Map<String, String>) {
        applicationScope.launch(Dispatchers.Main.immediate) {
            try {
                preferences.set(changes)
            } catch (_: java.io.IOException) {
                android.widget.Toast.makeText(this@CloudReaderApp, "Could not save reading settings.", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        // AndroidX loads this Application in an isolated PDF renderer with no access to app storage.
        if (android.os.Process.isIsolated()) return
        readingTime // Clear any leftover notification after an interrupted session.
        applicationScope.launch {
            preferences.selectedProviders.afterInitialDistinct().collect {
                applicationScope.launch { requestSync(SyncTrigger.PROVIDER_SELECTION) }
            }
        }
        applicationScope.launch {
            runCatching { library.seedDemoBook() }
            ready.complete(Unit)
        }
    }

    suspend fun requestSync(trigger: SyncTrigger): SyncOutcome {
        ready.await()
        syncRequests.update { it + 1 }
        return try {
            sync.request(trigger).also {
                syncOutcome.value = it
                if (it.successful.isNotEmpty() && it.failed.isEmpty()) {
                    try { preferences.set("sync.lastSuccess", System.currentTimeMillis().toString()) }
                    catch (_: java.io.IOException) { /* A local timestamp must not fail a completed sync. */ }
                }
            }
        } finally {
            syncRequests.update { it - 1 }
        }
    }
}
