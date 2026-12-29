package com.nuvio.app.features.discord

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import com.discord.socialsdk.rpc.IDiscordRpcCallback
import com.discord.socialsdk.rpc.IDiscordRpcConnection
import com.discord.socialsdk.rpc.IDiscordRpcService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.Executors
import kotlin.math.abs

internal actual object DiscordRpcRepository {
    private const val PREFS = "nuvio_discord_presence"
    private const val KEY_SETTINGS = "settings"
    private const val DEFAULT_APPLICATION_ID = "962990036020756480"
    private const val ACTION = "com.discord.socialsdk.rpc.IDiscordRpcService"
    private const val DISCORD_PACKAGE = "com.discord"
    private const val MAX_RETRIES = 3
    private const val READY_TIMEOUT_MS = 8_000L
    private const val PRESENCE_DEBOUNCE_MS = 350L
    private const val SEEK_THRESHOLD_MS = 3_000L

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { task -> Thread(task, "Discord-RPC") }
    private val state = MutableStateFlow(DiscordRpcUiState())
    actual val uiState: StateFlow<DiscordRpcUiState> = state

    private var appContext: Context? = null
    private var prefs: android.content.SharedPreferences? = null
    private var service: IDiscordRpcService? = null
    private var rpc: IDiscordRpcConnection? = null
    private var bound = false
    private var ready = false
    private var retries = 0
    private var nonce = 0L
    private var latest: DiscordPlaybackInfo? = null
    private var lastObserved: DiscordPlaybackInfo? = null
    private var lastObservedAt = 0L
    private var remoteActivitySet = false
    private var taskServiceStarted = false
    private var retryTask: Runnable? = null
    private var readyTimeoutTask: Runnable? = null
    private var presenceDebounceTask: Runnable? = null

    private val callback = object : IDiscordRpcCallback.Stub() {
        override fun onFrame(frame: String) {
            if (frame.contains("\"READY\"") || frame.contains("\"READY")) {
                main.post {
                    readyTimeoutTask?.let(main::removeCallbacks)
                    readyTimeoutTask = null
                    ready = true
                    retries = 0
                    state.value = state.value.copy(isConnected = true, lastError = null)
                    if (latest != null) schedulePresenceUpdate()
                }
            } else if (frame.contains("\"ERROR\"")) {
                main.post { state.value = state.value.copy(lastError = "Discord rejected the activity.") }
            }
        }

        override fun onClose(code: Int, message: String?) {
            main.post { reconnect("Discord RPC closed ($code).") }
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val remote = IDiscordRpcService.Stub.asInterface(binder)
            val appId = state.value.settings.applicationId.toLongOrNull()
                ?: DEFAULT_APPLICATION_ID.toLong()
            armReadyTimeout()
            worker.execute {
                val connection = runCatching { remote.connect(appId, "", callback) }.getOrNull()
                main.post {
                    if (!bound || !state.value.settings.enabled) {
                        runCatching { connection?.disconnect() }
                        return@post
                    }
                    if (connection == null) {
                        reconnect("Discord rejected the RPC handshake.")
                        return@post
                    }
                    rpc = connection
                    service = remote
                    runCatching {
                        binder.linkToDeath({ main.post { reconnect("Discord service stopped.") } }, 0)
                    }
                    state.value = state.value.copy(isConnected = ready, lastError = null)
                    if (ready && latest != null) schedulePresenceUpdate()
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            reconnect("Discord disconnected.")
        }

        override fun onBindingDied(name: ComponentName) {
            reconnect("Discord binding died.")
        }

        override fun onNullBinding(name: ComponentName) {
            reconnect("Discord did not provide its RPC service.")
        }
    }

    actual fun initialize(context: Any) {
        val app = (context as? Context)?.applicationContext ?: return
        if (appContext != null) return
        appContext = app
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = prefs?.getString(KEY_SETTINGS, null).orEmpty()
        val parts = stored.split('|')
        val settings = DiscordRpcSettings(
            enabled = parts.getOrNull(0) == "1",
            hideOnPause = parts.getOrNull(1) == "1",
            showTimestamps = parts.getOrNull(2) != "0",
            showPoster = parts.getOrNull(3) != "0",
            applicationId = parts.getOrNull(4)?.takeIf { it.isNotBlank() } ?: DEFAULT_APPLICATION_ID,
        )
        val installed = app.packageManager.getLaunchIntentForPackage(DISCORD_PACKAGE) != null
        state.value = DiscordRpcUiState(settings, installed)
        if (settings.enabled) {
            startTaskRemovalService()
            bind()
        }
    }

    actual fun setEnabled(enabled: Boolean) = updateSettings { it.copy(enabled = enabled) }
    actual fun setHideOnPause(enabled: Boolean) = updateSettings { it.copy(hideOnPause = enabled) }
    actual fun setShowTimestamps(enabled: Boolean) = updateSettings { it.copy(showTimestamps = enabled) }
    actual fun setShowPoster(enabled: Boolean) = updateSettings { it.copy(showPoster = enabled) }
    actual fun setApplicationId(applicationId: String) =
        updateSettings { it.copy(applicationId = applicationId.filter(Char::isDigit).take(20).ifBlank { DEFAULT_APPLICATION_ID }) }

    private fun updateSettings(transform: (DiscordRpcSettings) -> DiscordRpcSettings) {
        val previous = state.value.settings
        val updated = transform(previous)
        if (updated == previous) return
        state.value = state.value.copy(settings = updated, lastError = null)
        if (updated.applicationId != previous.applicationId && bound) {
            clearRemote()
            unbind()
        }
        prefs?.edit()?.putString(
            KEY_SETTINGS,
            listOf(if (updated.enabled) "1" else "0", if (updated.hideOnPause) "1" else "0",
                if (updated.showTimestamps) "1" else "0", if (updated.showPoster) "1" else "0",
                updated.applicationId).joinToString("|"),
        )?.apply()
        if (updated.enabled) {
            startTaskRemovalService()
            if (updated.applicationId != previous.applicationId) bind()
            latest?.let { info ->
                if (info.title.isBlank() || (updated.hideOnPause && info.isPaused)) clearRemote()
                else schedulePresenceUpdate()
            }
        } else {
            cancelPresenceDebounce()
            clearRemote()
            unbind()
            stopTaskRemovalService()
        }
    }

    actual fun updatePlayback(info: DiscordPlaybackInfo) {
        val now = SystemClock.elapsedRealtime()
        val previous = lastObserved
        val previousAt = lastObservedAt
        val isNewPlayback = previous == null || previous.title != info.title
        val metadataChanged = previous == null ||
            previous.title != info.title ||
            previous.subtitle != info.subtitle ||
            previous.artworkUrl != info.artworkUrl ||
            previous.durationMs != info.durationMs ||
            previous.isLive != info.isLive
        val playbackStateChanged = previous == null ||
            previous.isPlaying != info.isPlaying ||
            previous.isLoading != info.isLoading
        val seeked = previous != null && isSeek(previous, info, now - previousAt)

        lastObserved = info
        lastObservedAt = now
        latest = info

        if (!state.value.settings.enabled) return
        if (isNewPlayback) {
            resetRetryBudget()
            startTaskRemovalService()
            if (!ready && !bound) bind()
        }
        if (info.title.isBlank() || (state.value.settings.hideOnPause && info.isPaused)) {
            cancelPresenceDebounce()
            clearRemote()
            return
        }
        if (metadataChanged || playbackStateChanged || seeked) {
            if (!ready && !bound) bind()
            schedulePresenceUpdate()
        }
    }

    actual fun clearPlayback() {
        latest = null
        lastObserved = null
        lastObservedAt = 0L
        cancelPresenceDebounce()
        clearRemote()
    }

    actual fun onActivityResumed() {
        if (!state.value.settings.enabled) return
        resetRetryBudget()
        startTaskRemovalService()
        if (!ready && !bound) bind()
        latest?.let {
            if (it.title.isNotBlank() && !(state.value.settings.hideOnPause && it.isPaused)) {
                schedulePresenceUpdate()
            }
        }
    }

    actual fun onActivityDestroyed() {
        clearRemote()
        unbind()
    }

    actual fun onTaskRemoved() {
        clearPlayback()
        taskServiceStarted = false
    }

    private fun isSeek(previous: DiscordPlaybackInfo, current: DiscordPlaybackInfo, elapsedMs: Long): Boolean {
        val expectedAdvance = if (previous.isPlaying && !previous.isLive) elapsedMs.coerceAtLeast(0L) else 0L
        val actualAdvance = current.positionMs - previous.positionMs
        return abs(actualAdvance - expectedAdvance) > SEEK_THRESHOLD_MS
    }

    private fun schedulePresenceUpdate() {
        if (!state.value.settings.enabled) return
        cancelPresenceDebounce()
        presenceDebounceTask = Runnable {
            presenceDebounceTask = null
            val current = latest ?: return@Runnable
            if (!state.value.settings.enabled || current.title.isBlank() ||
                (state.value.settings.hideOnPause && current.isPaused)
            ) {
                clearRemote()
            } else if (ready) {
                sendPresence(current)
            } else if (!bound) {
                bind()
            }
        }.also { main.postDelayed(it, PRESENCE_DEBOUNCE_MS) }
    }

    private fun cancelPresenceDebounce() {
        presenceDebounceTask?.let(main::removeCallbacks)
        presenceDebounceTask = null
    }

    private fun armReadyTimeout() {
        readyTimeoutTask?.let(main::removeCallbacks)
        readyTimeoutTask = Runnable {
            readyTimeoutTask = null
            if (!ready && bound && state.value.settings.enabled) {
                reconnect("Discord did not send READY before the connection timed out.")
            }
        }.also { main.postDelayed(it, READY_TIMEOUT_MS) }
    }

    private fun resetRetryBudget() {
        retries = 0
        retryTask?.let(main::removeCallbacks)
        retryTask = null
    }

    private fun bind() {
        val context = appContext ?: return
        if (bound || !state.value.settings.enabled) return
        val actionIntent = Intent(ACTION).setPackage(DISCORD_PACKAGE)
        val explicitComponent = runCatching {
            val pm = context.packageManager
            val resolved = pm.queryIntentServices(actionIntent, PackageManager.MATCH_ALL)
                .firstOrNull()?.serviceInfo
            val serviceInfo = resolved ?: run {
                val packageInfo = if (Build.VERSION.SDK_INT >= 33) {
                    pm.getPackageInfo(DISCORD_PACKAGE, PackageManager.PackageInfoFlags.of(PackageManager.GET_SERVICES.toLong()))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(DISCORD_PACKAGE, PackageManager.GET_SERVICES)
                }
                packageInfo.services?.firstOrNull { it.exported && it.name.contains("rpc", ignoreCase = true) }
            }
            serviceInfo?.let { ComponentName(it.packageName, it.name) }
        }.getOrNull()
        val intent = explicitComponent?.let { Intent(ACTION).setComponent(it) } ?: actionIntent
        bound = try {
            context.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        } catch (error: Exception) {
            state.value = state.value.copy(lastError = error.message ?: "Discord is unavailable.")
            false
        }
        if (!bound) {
            state.value = state.value.copy(lastError = "Install or update the Discord app to enable Rich Presence.")
            scheduleBind()
        }
    }

    private fun scheduleBind() {
        if (!state.value.settings.enabled || retries >= MAX_RETRIES || retryTask != null) return
        retries++
        retryTask = Runnable {
            retryTask = null
            bind()
        }.also { main.postDelayed(it, 1_500L * retries) }
    }

    private fun sendPresence(info: DiscordPlaybackInfo) {
        val connection = rpc ?: return
        if (!ready || !state.value.settings.enabled) return
        val now = System.currentTimeMillis()
        val settings = state.value.settings
        if (info.title.isBlank() || (settings.hideOnPause && info.isPaused)) {
            clearRemote()
            return
        }
        val activity = buildJsonObject {
            put("name", "Nuvio")
            put("type", 3)
            put("details", info.title.take(128))
            info.subtitle?.takeIf { it.isNotBlank() }?.let { put("state", it.take(128)) }
            if (settings.showPoster && !info.artworkUrl.isNullOrBlank()) {
                put("assets", buildJsonObject {
                    put("large_image", info.artworkUrl.take(256))
                    put("large_text", info.title.take(128))
                })
            }
            if (settings.showTimestamps && info.isPlaying && !info.isLive && info.durationMs > 0L) {
                val start = (now - info.positionMs.coerceAtLeast(0L)).coerceAtLeast(0L)
                put("timestamps", buildJsonObject {
                    put("start", start)
                    put("end", start + info.durationMs)
                })
            }
        }
        val frame = buildJsonObject {
            put("cmd", "SET_ACTIVITY")
            put("args", buildJsonObject {
                put("pid", Process.myPid())
                put("activity", activity)
            })
            put("nonce", (++nonce).toString())
        }.toString()
        remoteActivitySet = true
        worker.execute {
            val failure = runCatching { connection.sendFrame(frame) }.exceptionOrNull()
            if (failure != null) main.post { reconnect(failure.message ?: "Unable to update Discord presence.") }
        }
    }

    private fun clearRemote() {
        val connection = rpc ?: return
        if (!ready || !remoteActivitySet) return
        remoteActivitySet = false
        val frame = buildJsonObject {
            put("cmd", "SET_ACTIVITY")
            put("args", buildJsonObject {
                put("pid", Process.myPid())
                put("activity", kotlinx.serialization.json.JsonNull)
            })
            put("nonce", (++nonce).toString())
        }.toString()
        worker.execute {
            val failure = runCatching { connection.sendFrame(frame) }.exceptionOrNull()
            if (failure != null) main.post { disconnect("Unable to clear Discord presence.") }
        }
    }

    private fun reconnect(message: String) {
        readyTimeoutTask?.let(main::removeCallbacks)
        readyTimeoutTask = null
        val context = appContext
        if (bound && context != null) {
            runCatching { context.unbindService(serviceConnection) }
            bound = false
        }
        disconnect(message)
        scheduleBind()
    }

    private fun disconnect(message: String) {
        ready = false
        remoteActivitySet = false
        val connection = rpc
        rpc = null
        if (connection != null) worker.execute { runCatching { connection.disconnect() } }
        service = null
        state.value = state.value.copy(isConnected = false, lastError = message)
    }

    private fun startTaskRemovalService() {
        val context = appContext ?: return
        if (taskServiceStarted) return
        try {
            context.startService(Intent(context, DiscordPresenceTaskService::class.java))
            taskServiceStarted = true
        } catch (error: Exception) {
            state.value = state.value.copy(lastError = error.message ?: "Unable to monitor app task removal.")
        }
    }

    private fun stopTaskRemovalService() {
        val context = appContext ?: return
        if (!taskServiceStarted) return
        runCatching { context.stopService(Intent(context, DiscordPresenceTaskService::class.java)) }
        taskServiceStarted = false
    }

    private fun unbind() {
        retryTask?.let(main::removeCallbacks)
        retryTask = null
        readyTimeoutTask?.let(main::removeCallbacks)
        readyTimeoutTask = null
        val context = appContext
        if (bound && context != null) runCatching { context.unbindService(serviceConnection) }
        bound = false
        disconnect("Disconnected.")
    }
}
