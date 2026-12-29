package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.discord.DiscordRpcRepository
import com.nuvio.app.isIos
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.discord_rpc_enable_description
import nuvio.composeapp.generated.resources.discord_rpc_enable_title
import nuvio.composeapp.generated.resources.discord_rpc_hide_on_pause_description
import nuvio.composeapp.generated.resources.discord_rpc_hide_on_pause_title
import nuvio.composeapp.generated.resources.discord_rpc_not_installed
import nuvio.composeapp.generated.resources.discord_rpc_section_presence
import nuvio.composeapp.generated.resources.discord_rpc_show_poster_description
import nuvio.composeapp.generated.resources.discord_rpc_show_poster_title
import nuvio.composeapp.generated.resources.discord_rpc_show_timestamps_description
import nuvio.composeapp.generated.resources.discord_rpc_show_timestamps_title
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun discordRpcSettingsContent(isTablet: Boolean) {
    val uiState by remember { DiscordRpcRepository.uiState }.collectAsStateWithLifecycle()
    val settings = uiState.settings
    Column(verticalArrangement = Arrangement.spacedBy(if (isTablet) 18.dp else 12.dp)) {
        SettingsSection(
            title = stringResource(Res.string.discord_rpc_section_presence),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                if (!isIos && !uiState.isDiscordInstalled) {
                    Text(
                        text = stringResource(Res.string.discord_rpc_not_installed),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                }
                SettingsSwitchRow(
                    title = stringResource(Res.string.discord_rpc_enable_title),
                    description = stringResource(Res.string.discord_rpc_enable_description),
                    checked = settings.enabled,
                    isTablet = isTablet,
                    onCheckedChange = DiscordRpcRepository::setEnabled,
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.discord_rpc_hide_on_pause_title),
                    description = stringResource(Res.string.discord_rpc_hide_on_pause_description),
                    checked = settings.hideOnPause,
                    isTablet = isTablet,
                    onCheckedChange = DiscordRpcRepository::setHideOnPause,
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.discord_rpc_show_timestamps_title),
                    description = stringResource(Res.string.discord_rpc_show_timestamps_description),
                    checked = settings.showTimestamps,
                    isTablet = isTablet,
                    onCheckedChange = DiscordRpcRepository::setShowTimestamps,
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.discord_rpc_show_poster_title),
                    description = stringResource(Res.string.discord_rpc_show_poster_description),
                    checked = settings.showPoster,
                    isTablet = isTablet,
                    onCheckedChange = DiscordRpcRepository::setShowPoster,
                )
                uiState.lastError?.takeIf(String::isNotBlank)?.let { error ->
                    SettingsGroupDivider(isTablet = isTablet)
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}
