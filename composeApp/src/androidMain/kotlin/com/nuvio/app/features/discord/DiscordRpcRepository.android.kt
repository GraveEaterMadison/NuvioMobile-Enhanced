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
import android.os.RemoteException
import com.discord.socialsdk.rpc.IDiscordRpcCallback
import com.discord.socialsdk.rpc.IDiscordRpcConnection
import com.discord.socialsdk.rpc.IDiscordRpcService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.Executors

internal actual object DiscordRpcRepository {
    private const val PREFS = "nuvio_discord_presence"
    private const val KEY_SETTINGS = "settings"
    private const val DEFAULT_APPLICATION_ID = "962990036020756480"
    private const val ACTION = "com.discord.socialsdk.rpc.IDiscordRpcService"
    private const val DISCORD_PACKAGE = "com.discord"
    private const val MAX_RETRIES = 3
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
    private var lastSentAt = 0L
    private var retryTask: Runnable? = null

    private val callback = object : IDiscordRpcCallback.Stub() {
        override fun onFrame(frame: String) {
            if (frame.contains("\"READY\"") || frame.contains("\"READY")) {
                main.post {
                    ready = true
                    retries = 0
                    state.value = state.value.copy(isConnected = true, lastError = null)
                    latest?.let(::sendPresence)
                }
            } else if (frame.contains("\"ERROR\"")) {
                main.post { state.value = state.value.copy(lastError = "Discord rejected the activity.") }
            }
        }

        override fun onClose(code: Int, message: String?) {
            main.post { if (ready) reconnect("Discord RPC closed ($code).") }
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val remote = IDiscordRpcService.Stub.asInterface(binder)
            val appId = state.value.settings.applicationId.toLongOrNull()
                ?: DEFAULT_APPLICATION_ID.toLong()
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
                    state.value = state.value.copy(isConnected = false, lastError = null)
                    if (ready) latest?.let(::sendPresence)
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
        if (settings.enabled) bind()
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
            bind()
            latest?.let(::sendPresence)
        } else {
            clearRemote()
            unbind()
        }
    }

    actual fun updatePlayback(info: DiscordPlaybackInfo) {
        latest = info
        if (!state.value.settings.enabled) return
        if (info.title.isBlank() || (state.value.settings.hideOnPause && info.isPaused)) {
            clearRemote()
            return
        }
        if (!ready) bind() else sendPresence(info)
    }

    actual fun clearPlayback() {
        latest = null
        clearRemote()
    }

    actual fun onActivityResumed() {
        latest?.let { if (state.value.settings.enabled && ready) sendPresence(it) else if (state.value.settings.enabled) bind() }
    }

    actual fun onActivityDestroyed() {
        clearRemote()
        unbind()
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
        if (!bound) state.value = state.value.copy(lastError = "Install or update the Discord app to enable Rich Presence.")
    }

    private fun scheduleBind() {
        if (!state.value.settings.enabled || retries >= MAX_RETRIES) return
        retries++
        retryTask?.let(main::removeCallbacks)
        retryTask = Runnable { bind() }.also { main.postDelayed(it, 1_500L * retries) }
    }

    private fun sendPresence(info: DiscordPlaybackInfo) {
        val connection = rpc ?: return
        if (!ready || !state.value.settings.enabled) return
        val now = System.currentTimeMillis()
        if (now - lastSentAt < 900L && info.isPlaying) return
        lastSentAt = now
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
        worker.execute {
            val failure = runCatching { connection.sendFrame(frame) }.exceptionOrNull()
            if (failure != null) main.post { reconnect(failure.message ?: "Unable to update Discord presence.") }
        }
    }

    private fun clearRemote() {
        val connection = rpc ?: return
        if (!ready) return
        try {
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
        } catch (_: Exception) {
            disconnect("Unable to clear Discord presence.")
        }
    }

    private fun reconnect(message: String) {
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
        val connection = rpc
        rpc = null
        if (connection != null) worker.execute { runCatching { connection.disconnect() } }
        service = null
        state.value = state.value.copy(isConnected = false, lastError = message)
    }

    private fun unbind() {
        retryTask?.let(main::removeCallbacks)
        retryTask = null
        val context = appContext
        if (bound && context != null) runCatching { context.unbindService(serviceConnection) }
        bound = false
        disconnect("Disconnected.")
    }
}
