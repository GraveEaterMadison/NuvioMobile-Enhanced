package com.nuvio.app.features.discord

import kotlinx.coroutines.flow.StateFlow

internal data class DiscordPlaybackInfo(
    val title: String,
    val subtitle: String? = null,
    val artworkUrl: String? = null,
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isLive: Boolean = false,
    val imdbId: String? = null,
) {
    val isPaused: Boolean get() = !isPlaying && !isLoading
}

internal data class DiscordRpcSettings(
    val enabled: Boolean = false,
    val hideOnPause: Boolean = false,
    val showTimestamps: Boolean = true,
    val showPoster: Boolean = true,
    val applicationId: String = "962990036020756480",
)

internal data class DiscordRpcUiState(
    val settings: DiscordRpcSettings = DiscordRpcSettings(),
    val isDiscordInstalled: Boolean = false,
    val isConnected: Boolean = false,
    val lastError: String? = null,
)

internal expect object DiscordRpcRepository {
    val uiState: StateFlow<DiscordRpcUiState>
    fun initialize(context: Any)
    fun setEnabled(enabled: Boolean)
    fun setHideOnPause(enabled: Boolean)
    fun setShowTimestamps(enabled: Boolean)
    fun setShowPoster(enabled: Boolean)
    fun setApplicationId(applicationId: String)
    fun updatePlayback(info: DiscordPlaybackInfo)
    fun clearPlayback()
    fun onActivityResumed()
    fun onActivityDestroyed()
    fun onTaskRemoved()
}
