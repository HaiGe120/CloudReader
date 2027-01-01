package io.github.haige120.cloudreader.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.haige120.cloudreader.core.agent.AgentConnection
import io.github.haige120.cloudreader.core.application.matchesReaderBook
import io.github.haige120.cloudreader.core.application.AppDestination
import io.github.haige120.cloudreader.core.model.ChatRecord
import io.github.haige120.cloudreader.core.model.ChatMessage
import io.github.haige120.cloudreader.core.model.nowFoundationSeconds
import io.github.haige120.cloudreader.core.assistant.AIProfile
import androidx.compose.ui.input.key.*
import io.github.haige120.cloudreader.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.collect
import io.github.haige120.cloudreader.core.application.SyncTrigger
import io.github.haige120.cloudreader.core.application.SyncRequestCoordinator
import java.awt.FileDialog
import java.awt.Frame
import java.nio.file.Path
import io.github.haige120.cloudreader.core.application.shareQuestion
import io.github.haige120.cloudreader.core.application.conversationsFor
import java.util.UUID

class SwingFilePicker : FilePicker {
    fun pickBooks(): List<Path> {
        val dialog = FileDialog(null as Frame?,"Import books",FileDialog.LOAD).apply {
            isMultipleMode=true
            filenameFilter=java.io.FilenameFilter { _,name -> name.substringAfterLast('.').lowercase() in BookFormat.entries.map{it.extension} }
        }
        return try { dialog.isVisible=true; dialog.files.map { it.toPath() } } finally { dialog.dispose() }
    }
    fun choosePromptFile(): Path? {
        val dialog = FileDialog(null as Frame?, "Save question as text", FileDialog.SAVE).apply { file = "Question.txt" }
        return try {
            dialog.isVisible = true
            dialog.files.firstOrNull()?.toPath()
        } finally { dialog.dispose() }
    }

    override fun pickBook():Path?=pickBooks().firstOrNull()
}

@Composable
@OptIn(kotlinx.coroutines.FlowPreview::class)
fun CloudReaderDesktopApp(repository: FileLibraryRepository, picker: SwingFilePicker, root:Path, externalImports:Pair<Long,List<Path>>? = null,
    initialDestination:AppDestination=AppDestination.LIBRARY, darkTheme:Boolean?=null,
    initialSettingsPage: SettingsPage = SettingsPage.GENERAL,
    canControl: () -> Boolean = { false }, onAgentReady: ((AgentConnection) -> Unit)? = null) {
    val scope=rememberCoroutineScope()
    val settings=remember{DesktopSettings(root.resolve("settings.properties"))}
    val secrets=remember{DesktopSecrets(root,settings)}
    val timer = remember(root) {
        val times = DesktopSettings(root.resolve("reading-time.properties"))
        io.github.haige120.cloudreader.core.application.ReadingTimer(
            load = { times.get(it).toLongOrNull() ?: 0L },
            save = { book, millis ->
                try {
                    times.save(mapOf(book to millis.toString()))
                } catch (_: java.io.IOException) {
                    System.err.println("Could not save reading time on this device.")
                }
            })
    }
    var libraryLayout by remember(settings) { mutableStateOf(LibraryLayout.load { settings.get(it) }) }
    val shelfState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    var settingsPage by rememberSaveable { mutableStateOf(initialSettingsPage) }
    var searchRequest by remember { mutableIntStateOf(0) }
    var appAppearance by remember { mutableStateOf(settings.get("app.appearance", "System")) }
    val appDark = darkTheme ?: when (appAppearance) {
        "Light" -> false
        "Dark" -> true
        else -> isSystemInDarkTheme()
    }
    val sync=remember{DesktopSync(repository,root.resolve("recovery/merge-candidates.jsonl"))}
    var destination by rememberSaveable { mutableStateOf(initialDestination) }
    var oauthBusy by remember { mutableStateOf(false) }
    var books by remember{mutableStateOf(repository.books())}
    var chats by remember{mutableStateOf(repository.chats())}
    val shelf = remember(books) { books.map(BookRecord::portable) }
    val byId = remember(books) { books.associateBy { io.github.haige120.cloudreader.core.model.canonicalUUID(it.id.value) } }
    var nearby by remember { mutableStateOf<String?>(null) }
    var selected by remember{mutableStateOf<BookRecord?>(null)}
    var search by rememberSaveable{mutableStateOf("")}
    var favorites by rememberSaveable{mutableStateOf(false)}
    var syncStatus by remember{mutableStateOf("Your shelf is ready offline")}
    var activeId by rememberSaveable{mutableStateOf<String?>(null)}
    var contextBook by remember{mutableStateOf<BookRecord?>(null)}
    var excerpt by remember{mutableStateOf<String?>(null)}
    var includeContext by rememberSaveable{mutableStateOf(false)}
    var draft by rememberSaveable{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var aiError by remember{mutableStateOf<String?>(null)}
    var consentWrite by remember { mutableStateOf<Job?>(null) }
    var requestJob by remember{mutableStateOf<Job?>(null)}
    val snackbar=remember{SnackbarHostState()}
    val changes=remember{kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity=1,onBufferOverflow=kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)}
    val requests=remember{SyncRequestCoordinator<String>{trigger->withContext(Dispatchers.IO){
        val stores=desktopStores(settings,secrets)
        if(stores.isEmpty()&&trigger!=SyncTrigger.MANUAL)"Your shelf is ready offline" else sync.sync(stores)
    }}}
    var positionWrite by remember { mutableStateOf<Job?>(null) }
    var displayedGeneration by remember { mutableLongStateOf(0L) }
    fun show(book: BookRecord) {
        displayedGeneration = repository.positionGeneration(book.id)
        selected = book
    }
    fun refresh() {
        books = repository.books()
        chats = repository.chats()
        selected?.let { current ->
            val latest = books.firstOrNull { it.id.value.equals(current.id.value, true) }
            if (latest == null) selected = null
            else if (displayedGeneration != repository.positionGeneration(current.id)) show(latest)
        }
    }
    var syncRequests by remember { mutableIntStateOf(0) }
    suspend fun synchronize(trigger:SyncTrigger){
        syncRequests++
        try {
            syncStatus = requests.request(trigger)
            if (syncStatus.startsWith("Synced to ")) withContext(Dispatchers.IO) {
                try { settings.save(mapOf("sync.lastSuccess" to System.currentTimeMillis().toString())) }
                catch (_: java.io.IOException) { /* Local display metadata only. */ }
            }
            refresh()
        }
        catch(cancelled:CancellationException){throw cancelled}
        catch(failure:Exception){syncStatus=failure.message?:"Sync needs attention"}
        finally { syncRequests-- }
    }
    LaunchedEffect(Unit){changes.debounce(2000).collect{synchronize(SyncTrigger.LOCAL_CHANGE)}}
    LaunchedEffect(Unit){synchronize(SyncTrigger.FOREGROUND)}
    fun task(scheduleSync: Boolean = true, action: suspend () -> Unit): Job = scope.launch {
        try {
            withContext(Dispatchers.IO) { action() }
            refresh()
            if (scheduleSync) changes.tryEmit(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            snackbar.showSnackbar(failure.message ?: "The operation failed.")
        }
    }
    val windowAvailable by rememberUpdatedState(canControl)
    val agent = remember(repository, scope) {
        AgentConnection(scope, DesktopAgentLibrary(repository, { selected }, ::show, { windowAvailable() }) {
            refresh()
            changes.tryEmit(Unit)
        })
    }
    DisposableEffect(agent) {
        onAgentReady?.invoke(agent)
        onDispose { agent.disconnect() }
    }
    fun open(book:BookRecord){show(book);task{repository.opened(book.id)}}
    fun ask(book: BookRecord?, selection: String?, surrounding: String? = null) {
        requestJob?.cancel()
        val latest = book?.let { source -> conversationsFor(chats, source.id.value).firstOrNull() }
        activeId = latest?.id
        contextBook = book
        excerpt = selection?.takeIf(String::isNotBlank)
        nearby = surrounding
        includeContext = latest?.includeBookContext ?: (book != null)
        draft = ""
        aiError = null
        destination = AppDestination.ASSISTANT
    }
    fun imports(paths:List<Path>){task{
        val results=repository.accept(paths)
        val first=results.filterIsInstance<ImportResult.Imported>().firstOrNull()?.book
        withContext(Dispatchers.Main){first?.let(::open);snackbar.showSnackbar("Imported ${results.count{it is ImportResult.Imported}} · failed ${results.count{it !is ImportResult.Imported}}")}
    }}
    fun request(chat: ChatRecord, saveQuestion: Boolean = false, source: BookRecord? = null) {
        if (requestJob?.isActive == true) return
        busy = true
        aiError = null
        requestJob = scope.launch {
            try {
                consentWrite?.join()
                val prepared = withContext(Dispatchers.IO) {
                    val result = if (chat.includeBookContext && source != null && chat.bookContext == null)
                        chat.copy(bookContext = readDesktopBookContext(source)) else chat
                    if (saveQuestion) repository.saveChat(result)
                    result
                }
                if (saveQuestion) {
                    activeId = prepared.id
                    draft = ""
                    refresh()
                    changes.tryEmit(Unit)
                }
                val answer = withContext(Dispatchers.IO) {
                    val profile = settings.profile()
                    desktopAnswer(profile, settings, secrets, prepared.messages,
                        listOfNotNull(prepared.bookTitle, prepared.bookDescription).joinToString(" — ")
                            .takeIf { prepared.includeBookContext && it.isNotBlank() },
                        prepared.selectedText.takeIf { prepared.includeBookContext },
                        prepared.bookContext.takeIf { prepared.includeBookContext })
                }
                val reply = ChatMessage(UUID.randomUUID().toString().uppercase(), "assistant", answer, nowFoundationSeconds())
                withContext(Dispatchers.IO) { repository.appendReply(prepared.id, reply) }
                refresh()
                changes.tryEmit(Unit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                aiError = failure.message ?: "AI request failed"
            } finally {
                if (requestJob === coroutineContext[Job]) {
                    busy = false
                    requestJob = null
                }
            }
        }
    }
    if (selected == null && destination == AppDestination.LIBRARY) {
        DisposableEffect(Unit) {
            val manager = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager()
            val shortcut = java.awt.KeyEventDispatcher { e ->
                if (e.id == java.awt.event.KeyEvent.KEY_PRESSED && e.keyCode == java.awt.event.KeyEvent.VK_F &&
                    (e.isControlDown || e.isMetaDown) && manager.activeWindow is java.awt.Frame) {
                    searchRequest++
                    true
                } else false
            }
            manager.addKeyEventDispatcher(shortcut)
            onDispose { manager.removeKeyEventDispatcher(shortcut) }
        }
    }
    LaunchedEffect(externalImports?.first){externalImports?.second?.takeIf{it.isNotEmpty()}?.let(::imports)}
    DisposableEffect(Unit){onDispose{requestJob?.cancel()}}
    CloudReaderTheme(darkTheme = appDark) {
        val reader=selected
        if(reader!=null){
            key(reader.id, reader.modifiedAt, displayedGeneration) {
                val generation = displayedGeneration
                DesktopReader(reader,root.resolve("reader-cache"),settings,secrets,appDark,timer=timer,onClose={selected=null;refresh()},
                    onFavorite={ favorite -> task { repository.setFavorite(reader.id, favorite) } },
                    onAnchor = { expected, location ->
                        val previous = positionWrite
                        positionWrite = task(scheduleSync = false) {
                            previous?.join()
                            repository.saveAnchor(reader.id, expected, location, generation)
                        }
                    },
                    onPosition = { fraction, location ->
                        // Preserve UI order across the IO thread pool, including a quick Find → Back.
                        val previous = positionWrite
                        positionWrite = task {
                            previous?.join()
                            repository.savePosition(reader.id, fraction, location, generation)
                        }
                    },
                    onAsk={text,surrounding->selected=null;ask(reader,text,surrounding)})
            }
        }else CloudReaderShell(destination, { settingsPage = SettingsPage.GENERAL; destination = it }, snackbar, layout = libraryLayout,
            onStorage = { settingsPage = SettingsPage.STORAGE; destination = AppDestination.SETTINGS },
            onLayoutChange = { next ->
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            settings.save(next.changesFrom(libraryLayout))
                        }
                        libraryLayout = next
                    } catch (_: java.io.IOException) {
                        snackbar.showSnackbar("Couldn’t save the library layout.")
                    }
                }
            }) { when(destination){
            AppDestination.LIBRARY -> shelfState.SaveableStateProvider("shelf") {
                LibraryContent(shelf,search,favorites,syncStatus,{search=it},{favorites=!favorites},
                {imports(picker.pickBooks())},{scope.launch{synchronize(SyncTrigger.MANUAL)}},onOpen={portable->byId[portable.id]?.let(::open)},
                onAsk={portable->ask(byId[portable.id],null)},
                onFavorite={portable->task{repository.setFavorite(BookId(portable.id),!portable.isBookmarked)}},
                onRename={ portable, title -> task {
                    check(repository.rename(BookId(portable.id), title)) { "This book is no longer in your library." }
                } },
                onRemove={portable->task{repository.remove(BookId(portable.id))}},
                onFinish = { portable -> task { repository.finish(BookId(portable.id)) } },
                lookup = { portable -> byId[portable.id]?.let { repository.files.shelf(it.sourcePath.toFile(), portable) } },
                elapsed = timer::elapsed, searchRequest = searchRequest, onSearchHandled = { searchRequest = 0 },
                lastSync = settings.get("sync.lastSuccess").toLongOrNull()?.let {
                    java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it))
                },
                cover={portable->byId[portable.id]?.let { desktopCover(it) }})
            }
            AppDestination.ASSISTANT->{
                val active=chats.firstOrNull{it.id==activeId}
                val source = (contextBook?.id?.value ?: active?.bookID)?.let { id -> books.firstOrNull { it.id.value.equals(id, true) } }
                val fromReader = contextBook != null
                val selectedPassage = if (fromReader) excerpt else active?.selectedText
                val bookText = if (fromReader) nearby else active?.bookContext
                val description = if (fromReader) source?.briefDescription else active?.bookDescription
                val preview = BookContextPreview(source?.title ?: active?.bookTitle, description, selectedPassage, bookText)
                fun send() {
                    val question = draft.trim()
                    if (busy || question.isEmpty()) return
                    val now = nowFoundationSeconds()
                    val chat = active ?: ChatRecord(UUID.randomUUID().toString().uppercase(), question.take(60),
                        bookID = source?.id?.value, bookTitle = source?.title, createdAt = now, modifiedAt = now)
                    val message = ChatMessage(UUID.randomUUID().toString().uppercase(), "user", question, now)
                    request(chat.copy(messages = chat.messages + message, selectedText = selectedPassage.takeIf { includeContext },
                        bookTitle = source?.title ?: chat.bookTitle, bookDescription = description.takeIf { includeContext },
                        bookContext = bookText.takeIf { includeContext }, includeBookContext = includeContext, modifiedAt = now),
                        saveQuestion = true, source = source)
                }
                AssistantContent(chats,active,draft,busy,includeContext,preview,aiError,
                    settings.assistantLabel(),
                    {draft=it},{id->
                        val chosen = chats.firstOrNull { it.id == id }
                        if (chosen != null) {
                            requestJob?.cancel()
                            activeId = id
                            if (!matchesReaderBook(contextBook?.id?.value, chosen.bookID)) {
                                contextBook = null
                                excerpt = null
                                nearby = null
                            }
                            draft = ""
                            aiError = null
                            includeContext = chosen.includeBookContext
                        }
                    },{
                        requestJob?.cancel(); contextBook=source; activeId=null; includeContext=source!=null; draft=""; aiError=null
                    },
                    {enabled ->
                        if (!busy) {
                            includeContext = enabled
                            active?.let { chat ->
                                val previous = consentWrite
                                consentWrite = task {
                                    previous?.join()
                                    repository.setChatContextConsent(chat.id, enabled)
                                }
                            }
                        }
                    },
                    onSend=::send, onCancel={requestJob?.cancel();aiError="Request stopped. You can retry."},
                    onRetry={active?.let{request(it.copy(includeBookContext=includeContext))}},
                    onDelete={active?.let{chat->requestJob?.cancel();task{repository.removeChat(chat.id);withContext(Dispatchers.Main){activeId=null;contextBook=null;excerpt=null;nearby=null;includeContext=false}}}},
                    bookID = source?.id?.value ?: active?.bookID,
                    onRead = source?.let { book -> { open(book) } },
                    shareLabel = "Save question",
                    onShare = {
                        val prompt = shareQuestion(draft, active, includeContext, source?.title ?: active?.bookTitle,
                            description, selectedPassage, bookText)
                        if (prompt.isBlank()) scope.launch { snackbar.showSnackbar("Enter a question first.") }
                        else picker.choosePromptFile()?.let { path ->
                            task(scheduleSync = false) {
                                java.nio.file.Files.writeString(path, prompt, java.nio.file.StandardOpenOption.CREATE_NEW)
                                withContext(Dispatchers.Main) { snackbar.showSnackbar("Question saved.") }
                            }
                        }
                    },
                    composerModifier=Modifier.onPreviewKeyEvent { event ->
                        if (event.isCtrlPressed && event.key == Key.Enter) {
                            if (event.type == KeyEventType.KeyDown) send()
                            true
                        } else false
                    })

            }
            AppDestination.SETTINGS->DesktopSettingsScreen(settings,secrets,agent,oauthBusy,
                page = settingsPage, onPage = { settingsPage = it }, syncStatus = syncStatus, syncing = syncRequests > 0,
                onSync = { scope.launch { synchronize(SyncTrigger.MANUAL) } }, onConnect={provider,updates,passwords,result->
                if(!oauthBusy){oauthBusy=true;scope.launch{
                    try{
                        withContext(Dispatchers.IO){
                            if(provider=="googleDrive")saveDesktopSettings(settings,secrets,updates.filterKeys{it.startsWith("googleDrive.")},passwords.filterKeys{it.startsWith("googleDrive.")})
                            else settings.save(mapOf("$provider.appKey" to updates["$provider.appKey"].orEmpty().trim()))
                            DesktopOAuth(settings,secrets).connect(provider)
                        }
                        result(true,"Storage connected. Backup is enabled for this destination.");changes.tryEmit(Unit)
                    }catch(cancelled:CancellationException){throw cancelled}
                    catch(failure:Exception){result(false,failure.message?:"Storage connection failed. Try Connect again.")}
                    finally{oauthBusy=false}
                }}
            },onSave={updates,passwords,result->
                scope.launch{
                    try{
                        withContext(Dispatchers.IO){saveDesktopSettings(settings,secrets,updates,passwords)}
                        appAppearance=settings.get("app.appearance","System")
                        result(true,"Settings saved on this device")
                        if (updates.keys.any { it.endsWith(".enabled") }) changes.tryEmit(Unit)
                    }catch(cancelled:CancellationException){throw cancelled}
                    catch(failure:Exception){result(false,failure.message?:"Settings could not be saved")}
                }
            })
        }}
    }
}

internal fun saveDesktopSettings(settings:DesktopSettings,secrets:DesktopSecrets,updates:Map<String,String>,passwords:Map<String,String>){
    if ("ai.localMode" in updates) LocalModel.from { updates[it].orEmpty() }
    val aiUpdates = mutableMapOf<String, String>()
    if ("ai.protocol" in updates || "ai.endpoint" in updates || !passwords["ai.apiKey"].isNullOrBlank()) {
        val previous = settings.profile()
        val next = previous.copy(protocol = updates["ai.protocol"] ?: previous.protocol, endpoint = updates["ai.endpoint"] ?: previous.endpoint)
        val origin = next.desktopOrigin()
        if (settings.get("ai.legacyKeyOrigin").isEmpty()) {
            aiUpdates["ai.legacyKeyOrigin"] = runCatching { previous.desktopOrigin() }.getOrDefault("invalid")
        }
        passwords["ai.apiKey"]?.trim()?.takeIf(String::isNotEmpty)?.let { secrets.write(originKey(origin), it) }
    }
    val preserved = updates.filterKeys { !it.startsWith("googleDrive.") }
    val googleUpdates = mutableMapOf<String, String>()
    if (updates.keys.any { it.startsWith("googleDrive.") }) {
        val google = DesktopOAuth(settings, secrets)
        val custom = updates["googleDrive.useCustomCredentials"]?.toBooleanStrictOrNull() ?: google.useCustomGoogleCredentials()
        val modeChanged = google.setGoogleConnectionMode(custom)
        val credentialsChanged = custom && "googleDrive.clientID" in updates &&
            google.saveGoogleCredentials(updates.getValue("googleDrive.clientID"), passwords["googleDrive.clientSecret"].orEmpty())
        if (modeChanged || credentialsChanged) googleUpdates["googleDrive.enabled"] = "false"
        else updates["googleDrive.enabled"]?.let { googleUpdates["googleDrive.enabled"] = it }
    }
    settings.save(preserved + aiUpdates + googleUpdates)
    passwords.filterKeys{it!="googleDrive.clientSecret" && it!="ai.apiKey"}.filterValues{it.isNotBlank()}.forEach{(key,value)->secrets.write(key,value)}
}

internal fun SettingsPage.owns(key: String): Boolean {
    val general = key in setOf("app.appearance", TRANSLATE_WORDS, TRANSLATION_LANGUAGE, "credentials.plaintext")
    return when (this) {
        SettingsPage.GENERAL -> general
        SettingsPage.AI -> !general && key.startsWith("ai.")
        SettingsPage.STORAGE -> !general && !key.startsWith("ai.")
    }
}

/** Compare only the storage form, including the inferred mode of older Google profiles. */
internal fun pendingStorageChanges(
    settings: DesktopSettings, secrets: DesktopSecrets, values: Map<String, String>, passwords: Map<String, String>,
): Boolean {
    val custom = values["googleDrive.useCustomCredentials"] == "true"
    fun active(key: String) = SettingsPage.STORAGE.owns(key) &&
        (custom || key !in setOf("googleDrive.clientID", "googleDrive.clientSecret"))
    return values.any { (key, value) ->
        active(key) && when (key) {
            "googleDrive.useCustomCredentials" -> DesktopOAuth(settings, secrets).useCustomGoogleCredentials() != custom
            else -> settings.get(key) != value
        }
    } || passwords.any { (key, value) -> active(key) && value.isNotEmpty() }
}

@Composable
internal fun DesktopSettingsScreen(settings:DesktopSettings,secrets:DesktopSecrets,agent:AgentConnection,busy:Boolean=false,
    page: SettingsPage, onPage: (SettingsPage) -> Unit, syncStatus: String, syncing: Boolean, onSync: () -> Unit,
    onConnect:(String,Map<String,String>,Map<String,String>,(Boolean,String)->Unit)->Unit,
    onSave:(Map<String,String>,Map<String,String>,(Boolean,String)->Unit)->Unit){
    val fields=listOf(TRANSLATE_WORDS,TRANSLATION_LANGUAGE,"ai.localMode","ai.localModel","ai.localPort","app.appearance","ai.webSearch","folder.path","folder.enabled","webdav.url","webdav.user","webdav.enabled","ai.name","ai.protocol","ai.model","ai.endpoint",
        "credentials.plaintext","googleDrive.clientID","googleDrive.enabled","googleDrive.useCustomCredentials","dropbox.appKey","dropbox.enabled","pcloud.appKey","pcloud.enabled",
        "sftp.enabled","sftp.host","sftp.port","sftp.username","sftp.directory","sftp.hostKey")
    var values by remember{mutableStateOf(fields.associateWith{settings.get(it,when(it){"ai.localPort"->"11434";"app.appearance"->"System";"ai.name"->"My AI";"ai.protocol"->"openAIResponses";"googleDrive.useCustomCredentials"->DesktopOAuth(settings,secrets).useCustomGoogleCredentials().toString();else->""})})}
    var passwords by remember{mutableStateOf(mapOf("ai.apiKey" to "","webdav.password" to "","googleDrive.clientSecret" to "","sftp.password" to ""))}
    var browseModels by remember { mutableStateOf(false) }
    var advancedGoogle by remember{mutableStateOf(false)}
    var feedback by remember{mutableStateOf<Pair<Boolean,String>?>(null)}
    var saving by remember{mutableStateOf(false)}
    fun edit(key: String, value: String) {
        if (key in setOf("ai.endpoint", "ai.protocol") && value != values[key]) {
            passwords = passwords + ("ai.apiKey" to "")
        }
        values = values + (key to value)
    }
    val useCustomGoogle=values["googleDrive.useCustomCredentials"]=="true"
    fun result(success: Boolean, message: String, saved: SettingsPage? = null) {
        feedback = success to message
        saving = false
        if (saved == SettingsPage.STORAGE || saved == null) edit("googleDrive.enabled", settings.get("googleDrive.enabled"))
        if (success && saved != null) passwords = passwords.mapValues { (key, value) -> if (saved.owns(key)) "" else value }
    }
    val savingPage = { next: SettingsPage -> feedback = null; onPage(next) }
    val destinations = values.count { it.key.endsWith(".enabled") && it.value == "true" }
    val status = when {
        syncing -> "Syncing…"
        destinations == 0 -> "No destinations selected"
        syncStatus != "Your shelf is ready offline" -> syncStatus
        destinations == 1 -> "1 destination selected"
        else -> "$destinations destinations selected"
    }
    SettingsPane(page, savingPage, actions = {
        Button(onClick = {
            saving = true
            onSave(values.filterKeys(page::owns), passwords.filterKeys(page::owns)) { success, message ->
                result(success, message, page)
            }
        }, enabled = !busy && !saving && !(page == SettingsPage.STORAGE && syncing)) {
            Text(if (saving) "Saving…" else "Save")
        }
    }) {
        feedback?.let { (success, message) -> ConnectionStatus(message, needsAttention = !success) }
        when (page) {
            SettingsPage.GENERAL -> {
                AppAppearance(values.getValue("app.appearance")) { edit("app.appearance", it) }
                SettingsGroup("Reading") {
                    SettingsLink(SettingsPage.AI, savingPage)
                    HorizontalDivider()
                    DesktopTranslationSettings(values, ::edit)
                    Text("Reading time pauses when this window loses focus and stays on this computer.",
                        style = MaterialTheme.typography.bodySmall)
                }
                SettingsGroup { AgentSettings(agent) }
                SettingsGroup { SettingsLink(SettingsPage.STORAGE, savingPage, status) }
                val version = remember {
                    val props = java.util.Properties()
                    DesktopSettings::class.java.getResourceAsStream("/release.properties")?.use { props.load(it) }
                    props.getProperty("version", "—")
                }
                LibraryInfo(version) {
                    runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI("https://github.com/HaiGe120/CloudReader")) }
                        .onFailure { feedback = false to "Open github.com/HaiGe120/CloudReader in your browser." }
                }
                SettingsGroup("Credential storage") {
                    Row{Checkbox(values["credentials.plaintext"]=="true",{edit("credentials.plaintext",it.toString())});Text("Allow plaintext credential fallback on this device")}
                    Text("Off by default. Enable only if no OS secret service is available and you accept credentials being readable in your local credential file. Restart after changing this option.",style=MaterialTheme.typography.bodySmall)
                    Text(secrets.description,style=MaterialTheme.typography.bodySmall)
                }
            }
            SettingsPage.STORAGE -> {
                val connected by produceState(emptySet<String>(), feedback, busy) {
                    value = withContext(Dispatchers.IO) {
                        listOf("googleDrive", "dropbox", "pcloud").filter { id ->
                            !secrets.read("$id.accessToken").isNullOrBlank() || !secrets.read("$id.refreshToken").isNullOrBlank()
                        }.toSet()
                    }
                }
                val pending = pendingStorageChanges(settings, secrets, values, passwords)
                val last = settings.get("sync.lastSuccess").toLongOrNull()?.let {
                    java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it))
                }
                SyncSummaryCard(if (pending) "Save changes to apply" else status,
                    destinations > 0 && !pending && !busy && !saving, syncing, onSync, last)
                Text("Sync destinations",fontFamily=FontFamily.Serif,fontSize=22.sp)
                Text("Connect Google Drive, choose your account and allow backup access. No client ID or secret is needed for the standard connection.",color=MaterialTheme.colorScheme.onSurfaceVariant)
                if(useCustomGoogle){
                    Text("This device uses a custom Google project. Its saved credentials are retained.")
                    TextButton(onClick={edit("googleDrive.useCustomCredentials","false")},enabled=!busy&&!saving){Text("Use standard Google connection")}
                }
                listOf("googleDrive" to "Google Drive","dropbox" to "Dropbox","pcloud" to "pCloud").forEach{(id,name)->
                    val selectedHere = values["$id.enabled"] == "true"
                    SyncDestinationCard(name, when {
                        selectedHere -> "Selected for sync"
                        id in connected -> "Connected"
                        else -> "Not connected"
                    }, selectedHere, enabled = !busy && !saving && !syncing && (selectedHere || id in connected),
                        onSelected={edit("$id.enabled",it.toString())}){
                        TextButton(onClick={feedback=null;onConnect(id,values.toMap(),passwords.toMap()){success,message->
                            result(success,message)
                            edit("$id.enabled",settings.get("$id.enabled"))
                            if(success&&id=="googleDrive")passwords=passwords+("googleDrive.clientSecret" to "")
                        }},enabled=!busy&&!saving){Text(if(busy)"Connecting…"else"Connect $name")}
                    }
                    val key=if(id=="googleDrive")"googleDrive.clientID" else "$id.appKey"
                    if(id!="googleDrive")OutlinedTextField(values[key].orEmpty(),{edit(key,it)},label={Text("$name app key")},modifier=Modifier.fillMaxWidth())
                }
                TextButton(onClick={advancedGoogle=!advancedGoogle}){Text(if(advancedGoogle)"Hide advanced Google settings"else"Advanced Google settings (optional)")}
                if(advancedGoogle){
                    Row{Switch(useCustomGoogle,{edit("googleDrive.useCustomCredentials",it.toString())},enabled=!busy&&!saving);Text("Use my own Google Cloud project",modifier=Modifier.padding(12.dp))}
                    Text("Standard connection uses CloudReader's app registration. A custom project is optional for developers and self-built apps. Changing modes needs a new connection; your library and saved custom credentials are kept.",color=MaterialTheme.colorScheme.onSurfaceVariant)
                    if(useCustomGoogle){
                        OutlinedTextField(values["googleDrive.clientID"].orEmpty(),{edit("googleDrive.clientID",it)},label={Text("Google OAuth client ID (Desktop app)")},singleLine=true,modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(passwords["googleDrive.clientSecret"].orEmpty(),{passwords=passwords+("googleDrive.clientSecret" to it)},label={Text("Desktop client secret (blank keeps saved value for this ID)")},visualTransformation=PasswordVisualTransformation(),singleLine=true,modifier=Modifier.fillMaxWidth())
                        Text("Use a Desktop app client, not a Web application or Android client. Enable the Drive API and configure consent/test users in that project. Save or Connect to apply.",color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text("Dropbox/pCloud registrations must permit a loopback redirect on 127.0.0.1. Authorization opens only when you choose Connect.",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                SyncDestinationCard("Folder","Back up to a folder on this computer",values["folder.enabled"]=="true",enabled = !syncing && (values["folder.enabled"] == "true" || !values["folder.path"].isNullOrBlank()),onSelected={edit("folder.enabled",it.toString())})
                TextButton(onClick = {
                    val picker = javax.swing.JFileChooser().apply {
                        fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
                        dialogTitle = "Choose a sync folder"
                    }
                    if (picker.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
                        edit("folder.path", picker.selectedFile.absolutePath)
                    }
                }) { Text("Choose a folder…") }
                OutlinedTextField(values["folder.path"].orEmpty(),{edit("folder.path",it)},label={Text("Folder path")},modifier=Modifier.fillMaxWidth())
                SyncDestinationCard("HTTPS WebDAV","Use your own HTTPS server",values["webdav.enabled"]=="true",enabled = !syncing && (values["webdav.enabled"] == "true" || values["webdav.url"]?.startsWith("https://") == true),onSelected={edit("webdav.enabled",it.toString())})
                listOf("webdav.url" to "HTTPS WebDAV URL","webdav.user" to "WebDAV username").forEach{(key,label)->OutlinedTextField(values[key].orEmpty(),{edit(key,it)},label={Text(label)},modifier=Modifier.fillMaxWidth())}
                OutlinedTextField(passwords["webdav.password"].orEmpty(),{passwords=passwords+("webdav.password" to it)},label={Text("WebDAV password (blank keeps saved value)")},visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
                Text("Sync one device at a time to avoid overwriting changes from other devices.",style=MaterialTheme.typography.bodySmall)
                SyncDestinationCard("SFTP","Connect with a pinned server public key",values["sftp.enabled"]=="true",enabled = !syncing && (values["sftp.enabled"] == "true" || (!values["sftp.host"].isNullOrBlank() && !values["sftp.hostKey"].isNullOrBlank())),onSelected={edit("sftp.enabled",it.toString())})
                listOf("sftp.host" to "SFTP host","sftp.port" to "Port (22)","sftp.username" to "SFTP username","sftp.directory" to "Remote directory (CloudReader)","sftp.hostKey" to "OpenSSH host public key").forEach{(key,label)->OutlinedTextField(values[key].orEmpty(),{edit(key,it)},label={Text(label)},modifier=Modifier.fillMaxWidth())}
                OutlinedTextField(passwords["sftp.password"].orEmpty(),{passwords=passwords+("sftp.password" to it)},label={Text("SFTP password (blank keeps saved value)")},visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
            }
            SettingsPage.AI -> {
                Text("Remote AI",fontFamily=FontFamily.Serif,fontSize=22.sp)
                listOf("ai.name" to "Profile name","ai.model" to "Model ID","ai.endpoint" to "Custom HTTPS endpoint (optional)").forEach{(key,label)->OutlinedTextField(values[key].orEmpty(),{edit(key,it)},label={Text(label)},modifier=Modifier.fillMaxWidth())}
                Column{listOf("openAIResponses","openAIChatCompletions","anthropicMessages").forEach{protocol->TextButton(onClick={edit("ai.protocol",protocol)}){Text((if(values["ai.protocol"]==protocol)"✓ " else "")+protocol)}}}
                OutlinedTextField(passwords["ai.apiKey"].orEmpty(),{passwords=passwords+("ai.apiKey" to it)},label={Text("API key (blank uses the saved key for this provider)")},visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
                TextButton(onClick={browseModels=true}) { Text("Browse provider models") }
                if (browseModels) {
                    val profile = AIProfile(protocol=values.getValue("ai.protocol"), endpoint=values.getValue("ai.endpoint"))
                    DesktopModelPicker(profile,passwords["ai.apiKey"].orEmpty(),settings,secrets,
                        onChoose={edit("ai.model",it);browseModels=false},onDismiss={browseModels=false})
                }
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(values["ai.webSearch"]=="true",{edit("ai.webSearch",it.toString())})
                    Text("Allow provider web search")
                }
                Text("On-device AI", style = MaterialTheme.typography.titleMedium)
                Text("Use an installed OpenAI-compatible model server on this computer for chat and translation. Local requests omit your remote API key and web search.")
                val mode = values["ai.localMode"].orEmpty()
                listOf("" to "Remote only", "fallback" to "Use a local model when the provider is unreachable",
                    "only" to "Local only").forEach { (id, label) ->
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        RadioButton(selected = mode == id, onClick = { edit("ai.localMode", id) })
                        TextButton(onClick = { edit("ai.localMode", id) }) { Text(label) }
                    }
                }
                if (mode.isNotEmpty()) {
                    OutlinedTextField(values["ai.localModel"].orEmpty(), { edit("ai.localModel", it) }, label = { Text("Local model ID") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(values["ai.localPort"].orEmpty(), { edit("ai.localPort", it) }, label = { Text("Port on 127.0.0.1") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("Choose a trusted local server. It receives the question, chat history and any book context you allow.")
                }
            }
        }
    }
}
