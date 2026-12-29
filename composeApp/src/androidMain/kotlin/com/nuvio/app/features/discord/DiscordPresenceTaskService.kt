package com.nuvio.app.features.discord

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/**
 * A started service receives onTaskRemoved when Android removes the app task
 * from Recents, allowing the Discord activity to be cleared before process exit.
 */
internal class DiscordPresenceTaskService : Service() {
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int =
        START_NOT_STICKY

    override fun onTaskRemoved(rootIntent: Intent?) {
        DiscordRpcRepository.onTaskRemoved()
        main.postDelayed({ stopSelf() }, 1_000L)
    }
}
