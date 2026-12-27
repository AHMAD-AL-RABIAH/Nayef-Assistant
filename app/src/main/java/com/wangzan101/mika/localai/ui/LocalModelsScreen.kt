package com.wangzan101.mika.localai.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.localai.LocalModelCatalog
import com.wangzan101.mika.localai.LocalModelManager
import com.wangzan101.mika.localai.LocalModelSpec
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.PillTone
import com.wangzan101.mika.ui.components.StatusPill
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import kotlinx.coroutines.launch

@Composable
fun LocalModelsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as MikaApp }
    val manager = remember(context) { LocalModelManager.get(context) }
    val state by manager.state.collectAsState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { manager.refreshDownloaded() }

    PageScaffold(stringResource(R.string.local_ai_title), onBack) {
        GroupCard(note = stringResource(R.string.local_ai_intro)) {
            val activeSpec = state.activeModelId?.let { LocalModelCatalog.byId(it) }
            val (statusText, tone) = when {
                state.serverRunning && activeSpec != null ->
                    stringResource(R.string.local_ai_status_active, activeSpec.name) to PillTone.Ok
                state.loadingModelId != null ->
                    stringResource(R.string.local_ai_status_loading) to PillTone.Accent
                else ->
                    stringResource(R.string.local_ai_status_idle) to PillTone.Neutral
            }
            ListRow(
                icon = MikaIcons.Spark,
                title = stringResource(R.string.local_ai_engine_title),
                note = state.error ?: stringResource(R.string.local_ai_engine_note),
                first = true,
            ) {
                StatusPill(statusText, tone)
            }
        }

        GroupLabel(stringResource(R.string.local_ai_catalog_group))
        LocalModelCatalog.models.forEach { spec ->
            LocalModelCard(
                spec = spec,
                downloaded = spec.id in state.downloadedIds,
                active = state.activeModelId == spec.id && state.serverRunning,
                loading = state.loadingModelId == spec.id,
                downloadProgress = if (state.download?.modelId == spec.id) state.download!!.progress else null,
                downloadBytes = if (state.download?.modelId == spec.id) state.download!!.downloadedBytes else 0L,
                downloadTotal = if (state.download?.modelId == spec.id) state.download!!.totalBytes else 0L,
                anyDownloading = state.download != null,
                onDownload = { manager.startDownload(spec) },
                onCancel = { manager.cancelDownload() },
                onActivate = {
                    scope.launch {
                        manager.activateModel(spec, app.providers)
                            .onSuccess {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.local_ai_activated_toast, spec.name),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                            .onFailure { err ->
                                Toast.makeText(context, err.message ?: "Error", Toast.LENGTH_LONG).show()
                            }
                    }
                },
                onDelete = {
                    scope.launch {
                        manager.deleteModel(spec)
                        Toast.makeText(context, context.getString(R.string.local_ai_deleted_toast), Toast.LENGTH_SHORT).show()
                    }
                },
            )
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun LocalModelCard(
    spec: LocalModelSpec,
    downloaded: Boolean,
    active: Boolean,
    loading: Boolean,
    downloadProgress: Float?,
    downloadBytes: Long,
    downloadTotal: Long,
    anyDownloading: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onActivate: () -> Unit,
    onDelete: () -> Unit,
) {
    GroupCard {
        ListRow(
            icon = MikaIcons.Spark,
            title = spec.name,
            note = "${spec.badge} · ${spec.sizeLabel} · ${spec.minRamGb}GB+ RAM\n${spec.description}",
            first = true,
        ) {
            if (active) {
                StatusPill(stringResource(R.string.local_ai_badge_active), PillTone.Ok)
            } else if (downloaded) {
                StatusPill(stringResource(R.string.local_ai_badge_ready), PillTone.Accent)
            } else {
                StatusPill(spec.sizeLabel, PillTone.Neutral)
            }
        }

        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            if (downloadProgress != null) {
                LinearProgressIndicator(
                    progress = { downloadProgress },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                )
                Spacer(Modifier.height(6.dp))
                val dlMb = downloadBytes / (1024 * 1024)
                val totMb = if (downloadTotal > 0L) downloadTotal / (1024 * 1024) else 0L
                Text(
                    text = if (totMb > 0L) "$dlMb MB / $totMb MB (${(downloadProgress * 100).toInt()}%)" else "$dlMb MB...",
                    style = com.wangzan101.mika.ui.theme.MikaType.Caption,
                    color = MikaTheme.colors.inkSoft,
                )
                Spacer(Modifier.height(8.dp))
                MikaButton(
                    text = stringResource(R.string.cancel),
                    onClick = onCancel,
                    kind = ButtonKind.Secondary,
                    size = ButtonSize.Small,
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!downloaded) {
                        MikaButton(
                            text = stringResource(R.string.local_ai_download, spec.sizeLabel),
                            onClick = onDownload,
                            enabled = !anyDownloading,
                            kind = ButtonKind.Primary,
                            size = ButtonSize.Small,
                        )
                    } else {
                        MikaButton(
                            text = when {
                                loading -> stringResource(R.string.local_ai_status_loading)
                                active -> stringResource(R.string.local_ai_badge_active)
                                else -> stringResource(R.string.local_ai_activate)
                            },
                            onClick = onActivate,
                            enabled = !loading,
                            kind = if (active) ButtonKind.Secondary else ButtonKind.Primary,
                            size = ButtonSize.Small,
                        )
                        MikaButton(
                            text = stringResource(R.string.local_ai_delete),
                            onClick = onDelete,
                            enabled = !loading,
                            kind = ButtonKind.Secondary,
                            size = ButtonSize.Small,
                        )
                    }
                }
            }
        }
    }
}
