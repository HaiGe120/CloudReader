package io.github.haige120.cloudreader.sync

import android.content.Context
import android.net.Uri
import io.github.haige120.cloudreader.data.CloudReaderPreferences
import io.github.haige120.cloudreader.data.ConversationRow
import io.github.haige120.cloudreader.data.LibraryDao
import io.github.haige120.cloudreader.data.LibraryRepository
import io.github.haige120.cloudreader.data.SecureVault
import io.github.haige120.cloudreader.data.toDomain
import io.github.haige120.cloudreader.data.toRow
import io.github.haige120.cloudreader.core.contract.SyncCodec as SharedSyncCodec
import io.github.haige120.cloudreader.domain.BookRecord
import io.github.haige120.cloudreader.domain.ConversationJsonAdapter
import io.github.haige120.cloudreader.domain.canonicalUUID
import io.github.haige120.cloudreader.domain.nowFoundationSeconds
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient

data class DestinationOutcome(val books: Int, val conversations: Int, val error: String? = null)
data class SyncOutcome(val successful: List<String>, val failed: Map<String, String>, val books: Int, val conversations: Int,
    val destinations: Map<String, DestinationOutcome> = emptyMap())

typealias SyncTrigger = io.github.haige120.cloudreader.core.application.SyncTrigger
internal typealias SyncRequestCoordinator = io.github.haige120.cloudreader.core.application.SyncRequestCoordinator<SyncOutcome>

internal suspend fun runSelectedDestinations(
    selected: List<String>,
    pass: suspend (String) -> Pair<Int, Int>,
): SyncOutcome {
    val destinations = selected.distinct().sorted()
    if (destinations.isEmpty()) return SyncOutcome(emptyList(), emptyMap(), 0, 0)
    val failed = linkedMapOf<String, String>()
    val outcomes = linkedMapOf<String, DestinationOutcome>()
    var bookCount = 0
    var chatCount = 0
    repeat(if (destinations.size > 1) 2 else 1) {
        for (provider in destinations) {
            try {
                val counts = pass(provider)
                bookCount = counts.first
                chatCount = counts.second
                failed.remove(provider)
                outcomes[provider] = DestinationOutcome(counts.first, counts.second)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                failed[provider] = error.localizedMessage ?: "Sync failed."
                outcomes[provider] = DestinationOutcome(0, 0, failed[provider])
            }
        }
    }
    return SyncOutcome(destinations.filterNot(failed::containsKey), failed, bookCount, chatCount, outcomes)
}

internal suspend fun <T> withRemoteStore(store: RemoteBookStore, action: suspend (RemoteBookStore) -> T): T =
    try { action(store) }
    finally { withContext(kotlinx.coroutines.NonCancellable) { store.close() } }

class SyncEngine(
    private val context: Context,
    private val dao: LibraryDao,
    private val library: LibraryRepository,
    private val preferences: CloudReaderPreferences,
    private val vault: SecureVault,
    private val storeFactory: (suspend (String) -> RemoteBookStore)? = null,
    private val clock: () -> Double = ::nowFoundationSeconds,
    private val googleToken: suspend () -> String? = { null },
) {
    private val syncMutex = Mutex()
    private val coordinator = SyncRequestCoordinator { _ -> performSync() }

    suspend fun request(trigger: SyncTrigger = SyncTrigger.MANUAL): SyncOutcome = coordinator.request(trigger)

    @Deprecated("Use request(trigger) so all trigger sources share the coordinator")
    suspend fun sync(): SyncOutcome = request(SyncTrigger.MANUAL)

    private suspend fun performSync(): SyncOutcome = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val destinations = preferences.selectedProviders.first().toList().sorted()
            runSelectedDestinations(destinations) { provider ->
                val store = (storeFactory ?: ::makeStore).invoke(provider)
                withRemoteStore(store) { syncOnce(it, provider) }
            }
        }
    }

    private suspend fun makeStore(provider: String): RemoteBookStore = when (provider) {
        "filesFolder" -> FolderStore(context, Uri.parse(preferences.cachedFolderUri() ?: error("Choose a folder in Settings.")))
        "webDAV" -> WebDavStore(preferences, vault)
        "sftp" -> SftpStore(context, vault)
        "dropbox" -> DropboxStore(vault, preferences)
        "pCloud" -> PCloudStore(vault)
        "googleDrive" -> {
            googleToken() ?: error("Reconnect Google Drive in Settings.")
            GoogleDriveStore(vault)
        }
        else -> error("Unknown sync destination: $provider")
    }

    private suspend fun CloudReaderPreferences.cachedFolderUri(): String? = get("folder.treeUri")

    internal suspend fun syncOnce(
        store: RemoteBookStore, provider: String,
        stateDirectory: java.io.File = java.io.File(context.filesDir, "CloudReader"),
    ): Pair<Int, Int> {
        val remoteBytes = store.read("manifest.json")
        // Run the shared JVM contract preflight before the Android adapter
        // applies its Room/local-file merge. This keeps wire safety rules in
        // one implementation while preserving the Android storage boundary.
        remoteBytes?.let { SharedSyncCodec.manifestFromJson(it) }
        var remote = remoteBytes?.let(SyncCodec::manifestFromJson) ?: SyncManifest(updatedAt = clock())
        val recovery = SyncRecoveryStore(java.io.File(stateDirectory, "sync-recovery-v1.json"))
        val (rootUnknown, rootConflicts) = SyncOpaqueManifestStore(
            java.io.File(stateDirectory, "sync-opaque-v1.json"),
        ).merge(remote.unknown)
        recovery.append(rootConflicts)
        remote = remote.copy(unknown = rootUnknown)

        for (deletion in remote.deletions) library.applyDeletion(deletion)
        remote.conversationDeletions.forEach { deletion ->
            val current = dao.allConversations().firstOrNull { it.id == canonicalUUID(deletion.conversationID) }
            val mergedDeletion = dao.conversationDeletions().firstOrNull { it.conversationID == deletion.conversationID }
            if (current != null && !MergePolicy.survives(current.modifiedAt, deletion.deletedAt)) dao.removeConversation(current.id)
            if (mergedDeletion == null || mergedDeletion.deletedAt < deletion.deletedAt) dao.putConversationDeletion(deletion.toRow())
        }

        val localChats = dao.allConversations().associate { it.id to ConversationJsonAdapter.decode(it.wireJson) }.toMutableMap()
        for (incoming in remote.conversations) {
            val id = canonicalUUID(incoming.id)
            val tombstone = dao.conversationDeletions().firstOrNull { it.conversationID == id }
            if (!MergePolicy.survives(incoming.modifiedAt, tombstone?.deletedAt)) continue
            val old = localChats[id]
            if (old != null) recovery.append(MergePolicy.chatCollisionRecovery(old, incoming))
            val merged = old?.let { SyncCodec.mergeChats(it, incoming) } ?: incoming
            localChats[id] = merged
            dao.putConversation(ConversationRow(merged.id, ConversationJsonAdapter.encode(merged).toString(), merged.modifiedAt))
            dao.clearConversationDeletion(id)
        }

        val groupedRemote = remote.books.groupBy { canonicalUUID(it.book.id) }
        val remoteByID = linkedMapOf<String, SyncedBook>()
        groupedRemote.forEach { (id, entries) ->
            val result = MergePolicy.mergeBooks(entries.map { MergePolicy.BookCandidate(it.book, it.sha256, it.unknown) })
            recovery.append(result.recovery)
            result.primary?.let { remoteByID[id] = SyncedBook(it.book, it.sha256, it.entryUnknown) }
        }
        val deletedAt = remote.deletions.groupBy { it.bookID }.mapValues { entry -> entry.value.maxOf { it.deletedAt } }
        for ((id, item) in remoteByID) {
            var localDomain = dao.book(id)?.toDomain()
            val localFile = localDomain?.let(library::fileFor)
            val localHash = localFile?.let(library.files::digest)
            if (localDomain != null && localHash == item.sha256 && groupedRemote[id]?.size == 1 &&
                localDomain.modifiedAt > item.book.modifiedAt && MergePolicy.survives(item.book.modifiedAt, deletedAt[id])) {
                localDomain = library.reconcileMetadata(localDomain, item.book)
                if (localDomain == null || library.fileFor(localDomain) != localFile) continue
            }
            val selected = if (localDomain != null && localHash != null) {
                val merged = MergePolicy.mergeBooks(listOf(
                    // Local managed filenames differ per device; normalize them to the wire candidate before tie-breaking.
                    MergePolicy.BookCandidate(localDomain.copy(fileName = item.book.fileName), localHash),
                    MergePolicy.BookCandidate(item.book, item.sha256, item.unknown),
                ))
                recovery.append(merged.recovery)
                merged.primary
            } else MergePolicy.BookCandidate(item.book, item.sha256, item.unknown)
            val selectedNeedsApply = selected != null && (
                localDomain == null || selected.book.modifiedAt > localDomain.modifiedAt ||
                    MergePolicy.equalTimeBookCandidateDiffers(localDomain, selected, localHash)
                )
            if (selectedNeedsApply) {
                val candidate = requireNotNull(selected)
                val deletion = dao.bookDeletions().firstOrNull { it.bookID == id }
                if (!MergePolicy.survives(candidate.book.modifiedAt, deletion?.deletedAt)) continue
                require(candidate.sha256.matches(Regex("[0-9a-f]{64}"))) { "${candidate.book.title} has an invalid SHA-256 value in the destination index." }
                val equalTimeSelection = localDomain?.modifiedAt == candidate.book.modifiedAt
                val metadataOnly = localHash == candidate.sha256 && localDomain?.format == candidate.book.format
                val installed = if (metadataOnly) {
                    library.updateSyncedBookMetadata(candidate.book, requireNotNull(localDomain))
                } else {
                    val data = store.read(SyncCodec.bookObjectName(candidate.book))
                        ?: error("Missing remote file for " + candidate.book.title)
                    require(sha256(data) == candidate.sha256) { "Downloaded content failed verification." }
                    check(localFile?.let(library.files::digest) == localHash) { "A local file changed during sync." }
                    library.installSyncedBook(candidate.book, data, expectedCurrent = localDomain,
                        allowEqualTimeReplacement = equalTimeSelection)
                }
                if (!installed) {
                    val latest = dao.book(id)
                    if (latest != null && latest.modifiedAt > candidate.book.modifiedAt) continue
                    if (!MergePolicy.survives(candidate.book.modifiedAt, dao.bookDeletion(id)?.deletedAt)) continue
                    error("The local copy changed during sync. Try again.")
                }
            }
        }

        // Resnapshot after suspending uploads. Never publish metadata for unverified bytes.
        val available = remoteByID.values.associate { SyncCodec.bookObjectName(it.book) to it.sha256 }.toMutableMap()
        var selectedBooks: List<SyncedBook>? = null
        var tombstones = emptyList<io.github.haige120.cloudreader.domain.BookTombstone>()
        for (attempt in 1..3) {
            val snapshot = library.snapshot()
            val merged = MergePolicy.mergeBookTombstones(remote.deletions + snapshot.bookDeletions)
            tombstones = merged.first
            recovery.append(merged.second)
            val deleted = tombstones.associateBy { it.bookID }
            val out = mutableListOf<SyncedBook>()
            var transferred = false
            for (book in snapshot.books) {
                val id = canonicalUUID(book.id)
                if (!MergePolicy.survives(book.modifiedAt, deleted[id]?.deletedAt)) continue
                val peer = remoteByID[id]
                val file = library.fileFor(book) ?: error("The local file is missing for " + book.title)
                val hash = library.files.digest(file)
                val name = SyncCodec.bookObjectName(book)
                if (available[name] != hash) {
                    val bytes = file.readBytes()
                    check(sha256(bytes) == hash) { "A book changed before upload. Try syncing again." }
                    store.write(name, bytes)
                    available[name] = hash
                    transferred = true
                }
                val fields = peer?.unknown ?: kotlinx.serialization.json.JsonObject(emptyMap())
                val wireBook = if (peer == null) book else {
                    val result = MergePolicy.mergeBooks(listOf(
                        MergePolicy.BookCandidate(book.copy(fileName = peer.book.fileName), hash),
                        MergePolicy.BookCandidate(peer.book, peer.sha256, peer.unknown),
                    ))
                    val winner = requireNotNull(result.primary)
                    check(winner.sha256 == hash && winner.book.modifiedAt <= book.modifiedAt) {
                        "A newer remote edition is pending. Try syncing again."
                    }
                    book.copy(unknownJson = winner.book.unknownJson)
                }
                out += SyncedBook(wireBook, hash, fields)
            }
            if (!transferred) { selectedBooks = out; break }
        }
        val outBooks = checkNotNull(selectedBooks) { "The library kept changing during sync. Try again." }

        val (chatTombstones, chatTombstoneRecovery) = MergePolicy.mergeConversationTombstones(
            remote.conversationDeletions + dao.conversationDeletions().map { it.toDomain() },
        )
        recovery.append(chatTombstoneRecovery)
        val chatDeletionByID = chatTombstones.associateBy { it.conversationID }
        val outChats = dao.allConversations().map { ConversationJsonAdapter.decode(it.wireJson) }.filter { chat ->
            chatDeletionByID[canonicalUUID(chat.id)]?.deletedAt?.let { it >= chat.modifiedAt } != true
        }

        val manifest = remote.copy(
            schemaVersion = 1, updatedAt = clock(), books = outBooks,
            deletions = tombstones, conversations = outChats, conversationDeletions = chatTombstones,
        )
        store.write("manifest.json", SyncCodec.manifestToJson(manifest).toString().toByteArray(Charsets.UTF_8))
        outBooks.forEach { library.published(it.book, provider) }
        return outBooks.size to outChats.size
    }

    companion object {
        fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
