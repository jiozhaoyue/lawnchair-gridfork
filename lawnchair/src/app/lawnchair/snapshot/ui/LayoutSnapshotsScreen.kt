package app.lawnchair.snapshot.ui

import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CompareArrows
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lawnchair.backup.LawnchairBackup
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.snapshot.LayoutSnapshotEntry
import app.lawnchair.snapshot.LayoutSnapshotIndex
import app.lawnchair.snapshot.LayoutSnapshotManager
import app.lawnchair.snapshot.SnapshotDiff
import app.lawnchair.ui.preferences.LocalIsExpandedScreen
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceLayout
import com.android.launcher3.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LayoutSnapshotsScreen(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs2 = preferenceManager2()

    var index by remember {
        mutableStateOf(LayoutSnapshotIndex(activeSnapshotId = null, nextVersionNumber = 1, snapshots = emptyList()))
    }
    var selectedBranch by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    var showCreateDialog by remember { mutableStateOf(false) }
    var editingEntry by remember { mutableStateOf<LayoutSnapshotEntry?>(null) }
    var restoringEntry by remember { mutableStateOf<LayoutSnapshotEntry?>(null) }
    var restoreDiff by remember { mutableStateOf<SnapshotDiff?>(null) }
    var diffDialogTarget by remember { mutableStateOf<Pair<LayoutSnapshotEntry, SnapshotDiff>?>(null) }
    var deletingEntry by remember { mutableStateOf<LayoutSnapshotEntry?>(null) }
    var exportingEntry by remember { mutableStateOf<LayoutSnapshotEntry?>(null) }

    val dateFormatter = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }

    fun reload() {
        scope.launch {
            index = LayoutSnapshotManager.loadIndex(context)
        }
    }

    LaunchedEffect(Unit) {
        reload()
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null || busy) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            runCatching {
                LayoutSnapshotManager.importSnapshot(
                    context = context,
                    sourceUri = uri,
                    name = "",
                    branch = selectedBranch ?: LayoutSnapshotManager.DEFAULT_BRANCH,
                )
            }.onSuccess {
                index = LayoutSnapshotManager.loadIndex(context)
                Toast.makeText(context, R.string.layout_snapshot_import_success, Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, R.string.layout_snapshot_action_failed, Toast.LENGTH_SHORT).show()
            }
            busy = false
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(LawnchairBackup.MIME_TYPE),
    ) { uri ->
        val entry = exportingEntry
        exportingEntry = null
        if (uri == null || entry == null || busy) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            runCatching {
                LayoutSnapshotManager.exportSnapshot(context, entry.id, uri)
            }.onSuccess {
                Toast.makeText(context, R.string.layout_snapshot_export_success, Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, R.string.layout_snapshot_action_failed, Toast.LENGTH_SHORT).show()
            }
            busy = false
        }
    }

    val branches = remember(index.snapshots) {
        index.snapshots.map { it.branch }.distinct().sorted()
    }
    val versionById = remember(index.snapshots) {
        index.snapshots.associate { it.id to it.versionNumber }
    }
    val visibleSnapshots = remember(index.snapshots, selectedBranch) {
        val branch = selectedBranch
        val filtered = if (branch == null) {
            index.snapshots
        } else {
            index.snapshots.filter { it.branch == branch }
        }
        filtered.sortedWith(
            compareByDescending<LayoutSnapshotEntry> { it.isPinned }
                .thenByDescending { it.createdAtMs },
        )
    }

    PreferenceLayout(
        label = stringResource(R.string.layout_snapshots_label),
        backArrowVisible = !LocalIsExpandedScreen.current,
        modifier = modifier,
    ) {
        PreferenceGroup {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = { showCreateDialog = true },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text(stringResource(R.string.layout_snapshot_create))
                }
                OutlinedButton(
                    onClick = { importLauncher.launch(LawnchairBackup.EXTRA_MIME_TYPES) },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FileDownload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text(stringResource(R.string.layout_snapshot_import))
                }
            }
            SwitchPreference(
                adapter = prefs2.autoLayoutSnapshot.getAdapter(),
                label = stringResource(R.string.layout_snapshot_auto_label),
                description = stringResource(R.string.layout_snapshot_auto_description),
            )
        }

        if (branches.size > 1) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = selectedBranch == null,
                    onClick = { selectedBranch = null },
                    label = { Text(stringResource(R.string.layout_snapshot_branch_all)) },
                )
                branches.forEach { branch ->
                    FilterChip(
                        selected = selectedBranch == branch,
                        onClick = { selectedBranch = if (selectedBranch == branch) null else branch },
                        label = { Text(branch) },
                    )
                }
            }
        }

        if (visibleSnapshots.isEmpty()) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            ) {
                Text(
                    text = stringResource(R.string.layout_snapshot_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                visibleSnapshots.forEach { entry ->
                    val isCurrent = entry.id == index.activeSnapshotId
                    val parentVer = entry.parentId?.let { versionById[it] }
                    SnapshotCard(
                        entry = entry,
                        isCurrent = isCurrent,
                        parentVersion = parentVer,
                        formattedTime = dateFormatter.format(Date(entry.createdAtMs)),
                        formattedSize = Formatter.formatShortFileSize(context, entry.sizeBytes),
                        busy = busy,
                        onRestore = {
                            restoringEntry = entry
                            restoreDiff = null
                            scope.launch {
                                restoreDiff = runCatching {
                                    LayoutSnapshotManager.diffWithCurrent(context, entry.id)
                                }.getOrNull()
                            }
                        },
                        onDiff = {
                            scope.launch {
                                runCatching {
                                    LayoutSnapshotManager.diffWithCurrent(context, entry.id)
                                }.onSuccess { diff ->
                                    diffDialogTarget = entry to diff
                                }.onFailure {
                                    Toast.makeText(
                                        context,
                                        R.string.layout_snapshot_action_failed,
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        },
                        onEdit = { editingEntry = entry },
                        onTogglePin = {
                            scope.launch {
                                index = LayoutSnapshotManager.togglePin(context, entry.id)
                            }
                        },
                        onExport = {
                            exportingEntry = entry
                            exportLauncher.launch("Lawnchair_v${entry.versionNumber}_${entry.name}.lawnchairbackup")
                        },
                        onDelete = { deletingEntry = entry },
                    )
                }
            }
        }
    }

    if (showCreateDialog) {
        SnapshotEditorDialog(
            title = stringResource(R.string.layout_snapshot_create),
            initialName = "v${index.nextVersionNumber}",
            initialNote = "",
            initialBranch = selectedBranch ?: LayoutSnapshotManager.DEFAULT_BRANCH,
            confirmLabel = stringResource(R.string.layout_snapshot_create),
            onDismiss = { showCreateDialog = false },
            onConfirm = { name, note, branch ->
                showCreateDialog = false
                scope.launch {
                    busy = true
                    runCatching {
                        LayoutSnapshotManager.captureSnapshot(
                            context = context,
                            name = name,
                            note = note,
                            branch = branch,
                            isAuto = false,
                        )
                    }.onSuccess {
                        index = LayoutSnapshotManager.loadIndex(context)
                        Toast.makeText(context, R.string.layout_snapshot_saved, Toast.LENGTH_SHORT).show()
                    }.onFailure {
                        Toast.makeText(context, R.string.layout_snapshot_action_failed, Toast.LENGTH_SHORT).show()
                    }
                    busy = false
                }
            },
        )
    }

    editingEntry?.let { entry ->
        SnapshotEditorDialog(
            title = stringResource(R.string.layout_snapshot_edit),
            initialName = entry.name,
            initialNote = entry.note,
            initialBranch = entry.branch,
            confirmLabel = stringResource(R.string.action_apply),
            onDismiss = { editingEntry = null },
            onConfirm = { name, note, branch ->
                editingEntry = null
                scope.launch {
                    index = LayoutSnapshotManager.updateMetadata(context, entry.id, name, note, branch)
                }
            },
        )
    }

    diffDialogTarget?.let { (entry, diff) ->
        SnapshotDiffDialog(
            entry = entry,
            diff = diff,
            onDismiss = { diffDialogTarget = null },
        )
    }

    restoringEntry?.let { entry ->
        var backupFirst by remember(entry.id) { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { restoringEntry = null },
            title = { Text(stringResource(R.string.layout_snapshot_restore_title, entry.versionNumber, entry.name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.layout_snapshot_restore_confirm))
                    restoreDiff?.let { diff ->
                        Text(
                            text = formatDiffSummary(diff),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = backupFirst,
                            onCheckedChange = { backupFirst = it },
                        )
                        Text(
                            text = stringResource(R.string.layout_snapshot_backup_before_restore),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !busy,
                    onClick = {
                        val targetId = entry.id
                        restoringEntry = null
                        scope.launch {
                            busy = true
                            runCatching {
                                LayoutSnapshotManager.restoreSnapshot(
                                    context = context,
                                    snapshotId = targetId,
                                    autoBackupBeforeRestore = backupFirst,
                                )
                            }.onFailure {
                                busy = false
                                Toast.makeText(
                                    context,
                                    R.string.backup_restore_error,
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.layout_snapshot_restore))
                }
            },
            dismissButton = {
                TextButton(onClick = { restoringEntry = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }

    deletingEntry?.let { entry ->
        AlertDialog(
            onDismissRequest = { deletingEntry = null },
            title = { Text(stringResource(R.string.layout_snapshot_delete_title)) },
            text = { Text(stringResource(R.string.layout_snapshot_delete_confirm, entry.versionNumber, entry.name)) },
            confirmButton = {
                Button(
                    onClick = {
                        val targetId = entry.id
                        deletingEntry = null
                        scope.launch {
                            index = LayoutSnapshotManager.deleteSnapshot(context, targetId)
                        }
                    },
                ) {
                    Text(stringResource(R.string.layout_snapshot_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingEntry = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SnapshotCard(
    entry: LayoutSnapshotEntry,
    isCurrent: Boolean,
    parentVersion: Int?,
    formattedTime: String,
    formattedSize: String,
    busy: Boolean,
    onRestore: () -> Unit,
    onDiff: () -> Unit,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isCurrent) {
                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SuggestionChip(
                    onClick = {},
                    label = { Text("v${entry.versionNumber}", fontWeight = FontWeight.Bold) },
                )
                if (isCurrent) {
                    SuggestionChip(
                        onClick = {},
                        label = { Text(stringResource(R.string.layout_snapshot_current)) },
                    )
                }
                if (entry.isAuto) {
                    SuggestionChip(
                        onClick = {},
                        label = { Text(stringResource(R.string.layout_snapshot_auto_tag)) },
                    )
                }
                SuggestionChip(
                    onClick = {},
                    label = { Text(entry.branch) },
                )
                if (entry.isPinned) {
                    SuggestionChip(
                        onClick = onTogglePin,
                        label = { Text(stringResource(R.string.layout_snapshot_pinned)) },
                    )
                }
            }

            Text(
                text = entry.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )

            val lineage = if (parentVersion != null) " · 基于 v$parentVersion" else ""
            Text(
                text = "$formattedTime$lineage",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val gridStr = if (entry.gridColumns > 0 && entry.gridRows > 0) {
                "${entry.gridColumns}×${entry.gridRows}"
            } else {
                "-"
            }
            Text(
                text = "$gridStr · ${entry.screenCount} 页 · ${entry.itemCount} 项 · ${entry.folderCount} 文件夹 · $formattedSize",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (entry.note.isNotBlank()) {
                Text(
                    text = entry.note,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            Spacer(modifier = Modifier.height(2.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AssistChip(
                    onClick = onRestore,
                    enabled = !busy,
                    label = { Text(stringResource(R.string.layout_snapshot_restore)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Restore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
                AssistChip(
                    onClick = onDiff,
                    enabled = !busy,
                    label = { Text(stringResource(R.string.layout_snapshot_diff)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.CompareArrows,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
                AssistChip(
                    onClick = onEdit,
                    enabled = !busy,
                    label = { Text(stringResource(R.string.layout_snapshot_edit)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
                AssistChip(
                    onClick = onTogglePin,
                    enabled = !busy,
                    label = {
                        Text(
                            stringResource(
                                if (entry.isPinned) {
                                    R.string.layout_snapshot_unpin
                                } else {
                                    R.string.layout_snapshot_pin
                                },
                            ),
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
                AssistChip(
                    onClick = onExport,
                    enabled = !busy,
                    label = { Text(stringResource(R.string.layout_snapshot_export)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.FileUpload,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
                AssistChip(
                    onClick = onDelete,
                    enabled = !busy,
                    label = { Text(stringResource(R.string.layout_snapshot_delete)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SnapshotEditorDialog(
    title: String,
    initialName: String,
    initialNote: String,
    initialBranch: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (name: String, note: String, branch: String) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var note by remember { mutableStateOf(initialNote) }
    var branch by remember { mutableStateOf(initialBranch) }
    val presetBranches = remember { listOf("main", "横屏", "竖屏", "实验") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.layout_snapshot_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(stringResource(R.string.layout_snapshot_note_label)) },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = branch,
                    onValueChange = { branch = it },
                    label = { Text(stringResource(R.string.layout_snapshot_branch_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    presetBranches.forEach { preset ->
                        FilterChip(
                            selected = branch == preset,
                            onClick = { branch = preset },
                            label = { Text(preset) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(name, note, branch) }) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

@Composable
private fun SnapshotDiffDialog(
    entry: LayoutSnapshotEntry,
    diff: SnapshotDiff,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.layout_snapshot_diff_title, entry.versionNumber, entry.name)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (diff.isIdentical) {
                    Text(stringResource(R.string.layout_snapshot_diff_identical))
                } else {
                    Text(
                        text = formatDiffSummary(diff),
                        fontWeight = FontWeight.Medium,
                    )
                    if (diff.added.isNotEmpty()) {
                        Text(
                            text = "当前新增 (${diff.added.size}):",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        diff.added.take(15).forEach {
                            Text("  + ${it.title}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (diff.removed.isNotEmpty()) {
                        Text(
                            text = "当前缺失 (${diff.removed.size}):",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        diff.removed.take(15).forEach {
                            Text("  - ${it.title}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (diff.changed.isNotEmpty()) {
                        Text(
                            text = "位置或尺寸变化 (${diff.changed.size}):",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        diff.changed.take(15).forEach {
                            Text("  ~ $it", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.ok))
            }
        },
    )
}

private fun formatDiffSummary(diff: SnapshotDiff): String {
    if (diff.isIdentical) return "与当前布局一致"
    val parts = mutableListOf<String>()
    if (diff.gridChanged) {
        parts.add("网格 ${diff.baseGrid} → ${diff.targetGrid}")
    }
    if (diff.screenDelta != 0) {
        val sign = if (diff.screenDelta > 0) "+" else ""
        parts.add("页数 $sign${diff.screenDelta}")
    }
    if (diff.added.isNotEmpty()) parts.add("新增 ${diff.added.size} 项")
    if (diff.removed.isNotEmpty()) parts.add("移除 ${diff.removed.size} 项")
    if (diff.changed.isNotEmpty()) parts.add("移动/缩放 ${diff.changed.size} 项")
    return parts.joinToString(" · ")
}
