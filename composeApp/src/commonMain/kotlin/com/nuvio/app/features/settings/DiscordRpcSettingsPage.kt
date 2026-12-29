package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.discord.DiscordRpcRepository
import com.nuvio.app.isIos
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.discord_rpc_application_id_description
import nuvio.composeapp.generated.resources.discord_rpc_application_id_title
import nuvio.composeapp.generated.resources.discord_rpc_save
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

internal fun LazyListScope.discordRpcSettingsContent(isTablet: Boolean) {
    item {
    val uiState by remember { DiscordRpcRepository.uiState }.collectAsStateWithLifecycle()
    val settings = uiState.settings
    var applicationIdDraft by rememberSaveable(settings.applicationId) { mutableStateOf(settings.applicationId) }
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
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(Res.string.discord_rpc_application_id_title),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = stringResource(Res.string.discord_rpc_application_id_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = applicationIdDraft,
                        onValueChange = { applicationIdDraft = it.filter(Char::isDigit).take(20) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    Button(
                        onClick = { DiscordRpcRepository.setApplicationId(applicationIdDraft) },
                        enabled = applicationIdDraft.isNotBlank() && applicationIdDraft != settings.applicationId,
                    ) {
                        Text(stringResource(Res.string.discord_rpc_save))
                    }
                }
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
}
