package io.github.haige120.cloudreader

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.lifecycle.withResumed
import io.github.haige120.cloudreader.core.agent.AgentBook
import io.github.haige120.cloudreader.core.agent.AgentFailure
import io.github.haige120.cloudreader.core.agent.AgentLibrary
import io.github.haige120.cloudreader.data.LibraryDao
import io.github.haige120.cloudreader.data.toDomain
import io.github.haige120.cloudreader.domain.BookRecord
import io.github.haige120.cloudreader.domain.nowFoundationSeconds
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A completed agent seek retires the old reader's checkpoint writer. In particular,
 * a late onStop from a PDF or EPUB activity cannot undo the committed seek.
 */
internal class ReaderSessions(private val scope: CoroutineScope, private val dao: LibraryDao) {
    private val commit = Mutex()
    private val sessions = mutableMapOf<String, WeakReference<ReaderSession>>()

    fun create(book: BookRecord) = create(book.id, book.progress, book.fileName)

    fun create(bookId: String, progressAtOpen: Double? = null, fileName: String? = null): ReaderSession {
        var expected = progressAtOpen
        lateinit var session: ReaderSession
        session = ReaderSession(bookId, scope, ReaderProgressWriter { id, progress, location ->
            commit.withLock {
                if (current(id) !== session) return@withLock
                if (dao.setProgressIfNeeded(id, progress, location, nowFoundationSeconds(), expected, fileName)) {
                    if (expected != null) expected = progress
                } else synchronized(sessions) {
                    if (sessions[id]?.get() === session) sessions.remove(id)
                }
            }
        })
        synchronized(sessions) {
            sessions.entries.removeAll { it.value.get() == null }
            sessions[bookId] = WeakReference(session)
        }
        return session
    }

    private fun current(id: String) = synchronized(sessions) { sessions[id]?.get() }
    suspend fun flush(id: String) { current(id)?.flush() }

    suspend fun move(id: String, fraction: Double, revision: String): BookRecord {
        flush(id)
        return commit.withLock {
            val saved = dao.moveIfCurrent(id, fraction, revision, nowFoundationSeconds())
                ?: throw AgentFailure("conflict")
            synchronized(sessions) { sessions.remove(id) }
            saved.toDomain()
        }
    }
}

/** The native preview activities are children of MainActivity. Never bring a background app forward. */
internal class AndroidAgentLibrary(
    private val activity: MainActivity,
    private val app: CloudReaderApp,
    private val currentText: () -> String?,
    private val display: (BookRecord) -> Unit,
) : AgentLibrary, Application.ActivityLifecycleCallbacks {
    private var foreground: Activity? = null
    override fun onActivityResumed(a: Activity) {
        if (a.taskId == activity.taskId) foreground = a
    }
    override fun onActivityPaused(a: Activity) { if (foreground === a) foreground = null }
    override fun onActivityCreated(a: Activity, state: Bundle?) {}
    override fun onActivityStarted(a: Activity) {}
    override fun onActivityStopped(a: Activity) {}
    override fun onActivityDestroyed(a: Activity) { if (foreground === a) foreground = null }
    override fun onActivitySaveInstanceState(a: Activity, state: Bundle) {}

    fun attach() {
        app.registerActivityLifecycleCallbacks(this)
        if (activity.lifecycle.currentState == androidx.lifecycle.Lifecycle.State.RESUMED) foreground = activity
    }
    fun detach() { app.unregisterActivityLifecycleCallbacks(this); foreground = null }

    private fun reader(): Activity? = foreground?.takeIf {
        it is PdfReaderActivity || it is PublicationReaderActivity || it is EpubReaderActivity
    }
    private fun requireVisible() {
        if ((foreground !== activity && reader() == null) || foreground?.isFinishing == true) throw AgentFailure("busy")
    }
    override fun activeBookId() = reader()?.intent?.getStringExtra("book_id") ?: currentText()
    private suspend fun BookRecord.forAgent() = withContext(Dispatchers.IO) {
        val display = if (format == "epub") {
            runCatching { app.library.files.epub(requireNotNull(app.library.fileFor(this@forAgent))).display(progress) }
                .getOrDefault(progress)
        } else progress
        AgentBook(id, title, display, modifiedAt, lastOpenedAt)
    }

    override suspend fun books(): List<AgentBook> {
        app.ready.await()
        activeBookId()?.let { app.sessions.flush(it) }
        return app.library.books.first().map { it.forAgent() }
    }

    private suspend fun resolve(id: String): BookRecord {
        app.ready.await()
        val book = app.database.libraryDao().book(id)?.toDomain() ?: throw AgentFailure("not_found")
        if (book.format.lowercase() !in setOf("txt", "pdf", "epub", "fb2", "cbz")) throw AgentFailure("unsupported")
        if (!withContext(Dispatchers.IO) { app.library.fileFor(book) != null }) throw AgentFailure("unavailable")
        requireVisible()
        return book
    }
    private suspend fun show(book: BookRecord) {
        requireVisible()
        reader()?.finish()
        withTimeoutOrNull(4000) { activity.lifecycle.withResumed { display(book) } } ?: throw AgentFailure("busy")
    }
    override suspend fun open(bookId: String): AgentBook {
        activeBookId()?.let { app.sessions.flush(it) }
        val book = resolve(bookId)
        if (activeBookId() != bookId) show(book)
        return book.forAgent()
    }
    override suspend fun move(bookId: String, fraction: Double, expectedRevision: String): AgentBook {
        val book = resolve(bookId)
        if (book.modifiedAt.toString() != expectedRevision) throw AgentFailure("conflict")
        val portable = if (book.format == "epub") withContext(Dispatchers.IO) {
            runCatching { app.library.files.epub(requireNotNull(app.library.fileFor(book))).portable(fraction) }
                .getOrElse { throw AgentFailure("unavailable") }
        } else fraction
        requireVisible()
        val saved = app.sessions.move(bookId, portable, expectedRevision)
        if (bookId == activeBookId()) show(saved)
        return saved.forAgent()
    }
}
