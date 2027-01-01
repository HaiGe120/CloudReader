package io.github.haige120.cloudreader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import io.github.haige120.cloudreader.core.application.ReadingTimer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Lifecycle alone misses focus changes in split screen and while the screen is locked. */
internal class ReadingTimeObserver(
    private val owner: LifecycleOwner,
    private val view: View,
    private val session: ReadingTimer.Session,
    private val onTick: ((Long) -> Unit)? = null,
) : DefaultLifecycleObserver, ViewTreeObserver.OnWindowFocusChangeListener {
    private var ticking: Job? = null

    init {
        view.viewTreeObserver.addOnWindowFocusChangeListener(this)
        owner.lifecycle.addObserver(this)
    }

    override fun onResume(owner: LifecycleOwner) = update(view.hasWindowFocus())
    override fun onPause(owner: LifecycleOwner) = update(false)
    override fun onWindowFocusChanged(hasFocus: Boolean) = update(hasFocus)
    override fun onDestroy(owner: LifecycleOwner) = close()

    private fun update(focused: Boolean) {
        if (!focused || !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            ticking?.cancel()
            ticking = null
            session.pause()
        } else if (ticking == null) {
            session.resume()
            ticking = owner.lifecycleScope.launch {
                while (true) {
                    if (onTick == null) delay(ReadingTimer.CHECKPOINT_MS)
                    else repeat((ReadingTimer.CHECKPOINT_MS / 1000).toInt()) {
                        onTick.invoke(session.elapsed())
                        delay(1000)
                    }
                    session.checkpoint()
                }
            }
        }
    }

    fun close() {
        owner.lifecycle.removeObserver(this)
        if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnWindowFocusChangeListener(this)
        ticking?.cancel()
        session.close()
    }
}

@Composable
internal fun rememberReadingTime(timer: ReadingTimer, book: String, ready: Boolean): ReadingTimer.Session? {
    if (!ready) return null
    val owner = LocalLifecycleOwner.current
    val view = LocalView.current
    val session = remember(timer, book, owner, view) { timer.Session(book) }
    DisposableEffect(session) {
        val observer = ReadingTimeObserver(owner, view, session)
        onDispose { observer.close() }
    }
    return session
}

/** Optional, quiet system timer. Neither the title nor book identifiers leave the reader. */
internal class AndroidReadingTime(context: Context) {
    private val storage = context.getSharedPreferences("reading_time", Context.MODE_PRIVATE)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private var previous: ReadingTimer.Session? = null
    private var dismissed = false

    init { notifications.cancel(NOTICE) }

    val timer = ReadingTimer(
        load = { storage.getLong(it, 0L) },
        save = { book, elapsed -> storage.edit().putLong(book, elapsed).apply() },
        now = SystemClock::uptimeMillis,
        publish = { session, running ->
            if (running == null) {
                previous = null
                notifications.cancel(NOTICE)
            } else if (showNotification && notifications.areNotificationsEnabled()) {
                try {
                    if (previous !== session) {
                        previous = session
                        dismissed = false
                        notifications.createNotificationChannel(NotificationChannel(
                            CHANNEL, "Reading time", NotificationManager.IMPORTANCE_LOW))
                    } else if (notifications.activeNotifications.none { it.id == NOTICE }) {
                        dismissed = true
                    }
                    if (!dismissed) {
                        val elapsed = session.elapsed()
                        val note = Notification.Builder(context, CHANNEL)
                            .setSmallIcon(R.drawable.ic_reading_time)
                            .setContentTitle(if (running) "Reading time" else "Reading paused")
                            .setWhen(System.currentTimeMillis() - elapsed)
                            .setShowWhen(running)
                            .setUsesChronometer(running)
                            .setOnlyAlertOnce(true)
                            .setVisibility(Notification.VISIBILITY_PUBLIC)
                            .setCategory(Notification.CATEGORY_STATUS)
                            .apply { if (!running) setContentText(ReadingTimer.formatted(elapsed)) }
                            .setTimeoutAfter(if (running) 86_400_000L else 3_600_000L)
                            .build()
                        notifications.notify(NOTICE, note)
                    }
                } catch (_: SecurityException) {
                    // Permission can be revoked independently of the in-reader clock.
                }
            }
        },
    )

    var showNotification: Boolean
        get() = storage.getBoolean("showNotification", false)
        set(value) {
            storage.edit().putBoolean("showNotification", value).apply()
            if (!value) notifications.cancel(NOTICE)
        }

    private companion object {
        const val CHANNEL = "reading-time"
        const val NOTICE = 7315
    }
}

@Composable
internal fun ReadingNotificationSetting(app: CloudReaderApp, message: (String) -> Unit) {
    val manager = app.getSystemService(NotificationManager::class.java)
    val enabled = remember { androidx.compose.runtime.mutableStateOf(app.readingTime.showNotification && manager.areNotificationsEnabled()) }
    fun set(value: Boolean) {
        enabled.value = value
        app.readingTime.showNotification = value
    }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { allowed ->
        set(allowed)
        if (!allowed) message("Reading time still appears inside your book.")
    }
    androidx.compose.foundation.layout.Row(
        modifier = androidx.compose.ui.Modifier.toggleable(enabled.value, role = androidx.compose.ui.semantics.Role.Switch) { value ->
            when {
                !value || manager.areNotificationsEnabled() -> set(value)
                android.os.Build.VERSION.SDK_INT >= 33 -> launcher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                else -> message("Enable CloudReader notifications in Android settings first.")
            }
        },
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Text("Show reading time in notifications", androidx.compose.ui.Modifier.weight(1f))
        androidx.compose.material3.Switch(enabled.value, onCheckedChange = null)
    }
    androidx.compose.material3.Text("The timer pauses when you switch apps. The optional notification shows time only.",
        style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
}
