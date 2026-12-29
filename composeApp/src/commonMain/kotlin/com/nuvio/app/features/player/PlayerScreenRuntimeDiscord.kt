package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import com.nuvio.app.core.i18n.localizedSeasonEpisodeCode
import com.nuvio.app.features.discord.DiscordPlaybackInfo
import com.nuvio.app.features.discord.DiscordRpcRepository
import kotlinx.coroutines.flow.distinctUntilChanged

private val discordImdbIdPattern = Regex("tt\\d{5,}")

@Composable
internal fun PlayerScreenRuntime.BindDiscordRpcEffects() {
    val subtitle = remember(activeSeasonNumber, activeEpisodeNumber, activeEpisodeTitle, isLiveTvPlayback) {
        if (isLiveTvPlayback || activeSeasonNumber == null || activeEpisodeNumber == null) null
        else buildList {
            localizedSeasonEpisodeCode(activeSeasonNumber!!, activeEpisodeNumber!!)?.let(::add)
            activeEpisodeTitle?.takeIf(String::isNotBlank)?.let(::add)
        }.takeIf { it.isNotEmpty() }?.joinToString(" - ")
    }
    val currentSubtitle = rememberUpdatedState(subtitle)
    LaunchedEffect(Unit) {
        snapshotFlow {
            if (playerSettingsUiState.privateViewingEnabled) return@snapshotFlow null
            val snapshot = playbackSnapshot
            val displayTitle = if (isLiveTvPlayback) activeStreamTitle.ifBlank { title } else title.ifBlank { activeStreamTitle }
            val imdbId = if (isLiveTvPlayback) null else discordImdbIdPattern.find(parentMetaId)?.value
                ?: activeVideoId?.let { discordImdbIdPattern.find(it)?.value }
                ?: listOfNotNull(metaUiState.meta, playerMeta).firstNotNullOfOrNull { it.imdbId?.let(discordImdbIdPattern::find)?.value }
            val artwork = (if (isLiveTvPlayback) listOf(activeLogo, poster, background) else listOf(poster, background))
                .firstOrNull { !it.isNullOrBlank() && it.length <= 256 }
            DiscordPlaybackInfo(
                title = displayTitle,
                subtitle = currentSubtitle.value,
                artworkUrl = artwork,
                isPlaying = snapshot.isPlaying,
                isLoading = snapshot.isLoading,
                positionMs = snapshot.positionMs,
                durationMs = snapshot.durationMs,
                isLive = isLiveTvPlayback,
                imdbId = imdbId,
            )
        }.distinctUntilChanged().collect { info ->
            if (info == null) DiscordRpcRepository.clearPlayback()
            else DiscordRpcRepository.updatePlayback(info)
        }
    }
    DisposableEffect(Unit) {
        onDispose { DiscordRpcRepository.clearPlayback() }
    }
}
