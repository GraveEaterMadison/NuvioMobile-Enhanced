package com.nuvio.app.features.discord

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal actual object DiscordRpcRepository {
    private val state = MutableStateFlow(DiscordRpcUiState())
    actual val uiState: StateFlow<DiscordRpcUiState> = state
    actual fun initialize(context: Any) = Unit
    actual fun setEnabled(enabled: Boolean) = Unit
    actual fun setHideOnPause(enabled: Boolean) = Unit
    actual fun setShowTimestamps(enabled: Boolean) = Unit
    actual fun setShowPoster(enabled: Boolean) = Unit
    actual fun setApplicationId(applicationId: String) = Unit
    actual fun updatePlayback(info: DiscordPlaybackInfo) = Unit
    actual fun clearPlayback() = Unit
    actual fun onActivityResumed() = Unit
    actual fun onActivityDestroyed() = Unit
    actual fun onTaskRemoved() = Unit
}
