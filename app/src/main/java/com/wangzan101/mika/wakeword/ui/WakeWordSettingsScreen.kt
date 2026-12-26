package com.wangzan101.mika.wakeword.ui

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.InputRow
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.PillTone
import com.wangzan101.mika.ui.components.SegmentedControl
import com.wangzan101.mika.ui.components.StatusPill
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.wakeword.WakeLanguageMode
import com.wangzan101.mika.wakeword.WakeRuntimeStatus
import com.wangzan101.mika.wakeword.WakeWordService
import com.wangzan101.mika.wakeword.WakeWordSettings

@Composable
fun WakeWordSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as MikaApp }
    val wakeSettings = remember(context) { WakeWordSettings.get(context) }
    val config by wakeSettings.config.collectAsState()
    val status by wakeSettings.status.collectAsState()
    val lastCommand by wakeSettings.lastCommand.collectAsState()
    val autonomous by app.approvals.autonomous.collectAsState()

    var hasMic by remember { mutableStateOf(WakeWordService.hasMicPermission(context)) }
    var phrasesDraft by remember(config.wakePhrasesText) { mutableStateOf(config.wakePhrasesText) }
    val defaultTestCmd = stringResource(R.string.wake_test_command_default)
    var testCommand by remember { mutableStateOf(defaultTestCmd) }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasMic = granted
        if (granted) {
            wakeSettings.update { it.copy(enabled = true) }
            WakeWordService.start(context)
        } else {
            Toast.makeText(context, context.getString(R.string.wake_mic_permission_needed), Toast.LENGTH_LONG).show()
        }
    }

    fun toggleListening(enable: Boolean) {
        if (enable && !WakeWordService.hasMicPermission(context)) {
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        wakeSettings.update { it.copy(enabled = enable) }
        if (enable) WakeWordService.start(context) else WakeWordService.stop(context)
    }

    PageScaffold(stringResource(R.string.wake_title), onBack) {
        GroupCard {
            ListRow(
                icon = MikaIcons.Mic,
                title = stringResource(R.string.wake_enable),
                note = stringResource(R.string.wake_enable_note),
                first = true,
                onClick = { toggleListening(!config.enabled) },
            ) {
                MikaSwitch(config.enabled, ::toggleListening)
            }
            if (!hasMic) {
                ListRow(
                    icon = MikaIcons.Shield,
                    title = stringResource(R.string.wake_mic_grant),
                    note = stringResource(R.string.wake_mic_permission_needed),
                    onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                )
            }
        }

        GroupLabel(stringResource(R.string.wake_status_group))
        GroupCard {
            val (statusLabel, statusTone) = when (val s = status) {
                WakeRuntimeStatus.Listening -> stringResource(R.string.wake_status_listening) to PillTone.Ok
                WakeRuntimeStatus.AwaitingCommand -> stringResource(R.string.wake_status_awaiting_command) to PillTone.Accent
                WakeRuntimeStatus.Paused -> stringResource(R.string.wake_status_paused) to PillTone.Warn
                WakeRuntimeStatus.Stopped -> stringResource(R.string.wake_status_stopped) to PillTone.Neutral
                is WakeRuntimeStatus.Error -> stringResource(R.string.wake_status_error, s.detail) to PillTone.Warn
            }
            ListRow(MikaIcons.Wave, stringResource(R.string.wake_status_group), first = true) {
                StatusPill(statusLabel, statusTone)
            }
            ListRow(
                icon = MikaIcons.Chats,
                title = stringResource(R.string.wake_last_heard),
                note = lastCommand.ifBlank { stringResource(R.string.wake_last_heard_none) },
            )
        }

        GroupLabel(stringResource(R.string.wake_phrases_group))
        GroupCard(note = stringResource(R.string.wake_phrases_note)) {
            InputRow(
                label = stringResource(R.string.wake_phrases_label),
                value = phrasesDraft,
                onChange = { next ->
                    phrasesDraft = next
                    wakeSettings.update { it.copy(wakePhrasesText = next) }
                },
                placeholder = stringResource(R.string.wake_phrases_hint),
                first = true,
            )
        }

        GroupLabel(stringResource(R.string.wake_behavior_group))
        GroupCard {
            ListRow(null, stringResource(R.string.wake_language_label), first = true)
            SegmentedControl(
                options = listOf(
                    stringResource(R.string.wake_lang_ar),
                    stringResource(R.string.wake_lang_en),
                    stringResource(R.string.wake_lang_auto),
                ),
                selected = config.languageMode.ordinal,
                onSelect = { index ->
                    val mode = WakeLanguageMode.entries[index]
                    wakeSettings.update { it.copy(languageMode = mode) }
                    if (config.enabled) WakeWordService.start(context)
                },
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
            ListRow(
                icon = MikaIcons.Wave,
                title = stringResource(R.string.wake_spoken_reply),
                note = stringResource(R.string.wake_spoken_reply_note),
                onClick = { wakeSettings.update { it.copy(spokenReply = !it.spokenReply) } },
            ) {
                MikaSwitch(config.spokenReply, { v -> wakeSettings.update { it.copy(spokenReply = v) } })
            }
            ListRow(
                icon = MikaIcons.Refresh,
                title = stringResource(R.string.wake_auto_boot),
                note = stringResource(R.string.wake_auto_boot_note),
                onClick = { wakeSettings.update { it.copy(autoStartOnBoot = !it.autoStartOnBoot) } },
            ) {
                MikaSwitch(config.autoStartOnBoot, { v -> wakeSettings.update { it.copy(autoStartOnBoot = v) } })
            }
            ListRow(
                icon = MikaIcons.Spark,
                title = stringResource(R.string.wake_autonomous_mode),
                note = stringResource(R.string.wake_autonomous_mode_note),
                onClick = { app.approvalControl.setAutonomous(!autonomous) },
            ) {
                MikaSwitch(autonomous, { app.approvalControl.setAutonomous(it) })
            }
        }

        GroupLabel(stringResource(R.string.wake_test_group))
        GroupCard {
            InputRow(
                label = stringResource(R.string.wake_test_command_label),
                value = testCommand,
                onChange = { testCommand = it },
                placeholder = defaultTestCmd,
                first = true,
            )
            Spacer(Modifier.height(8.dp))
            MikaButton(
                text = stringResource(R.string.wake_test_run),
                onClick = {
                    val cmd = testCommand.trim()
                    if (cmd.isNotEmpty()) {
                        WakeWordService.dispatchManualTest(context, cmd)
                        onBack()
                    }
                },
                kind = ButtonKind.Primary,
                size = ButtonSize.Large,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            Spacer(Modifier.height(4.dp))
        }
    }
}
