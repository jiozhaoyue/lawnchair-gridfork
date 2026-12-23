package app.lawnchair.snapshot

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import app.lawnchair.LawnchairProto.BackupInfo
import app.lawnchair.backup.LawnchairBackup
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.util.restartLauncher
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings
import com.patrykmichalik.opto.core.firstBlocking
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class SnapshotItemRecord(
    val key: String,
    val title: String,
    val itemType: Int,
    val container: Int,
    val screen: Int,
    val cellX: Int,
    val cellY: Int,
    val spanX: Int,
    val spanY: Int,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("key", key)
        put("title", title)
        put("itemType", itemType)
        put("container", container)
        put("screen", screen)
        put("cellX", cellX)
        put("cellY", cellY)
        put("spanX", spanX)
        put("spanY", spanY)
    }

    companion object {
        fun fromJson(obj: JSONObject): SnapshotItemRecord = SnapshotItemRecord(
            key = obj.optString("key", ""),
            title = obj.optString("title", ""),
            itemType = obj.optInt("itemType", 0),
            container = obj.optInt("container", -100),
            screen = obj.optInt("screen", 0),
            cellX = obj.optInt("cellX", 0),
            cellY = obj.optInt("cellY", 0),
            spanX = obj.optInt("spanX", 1),
            spanY = obj.optInt("spanY", 1),
        )
    }
}

data class LayoutSnapshotEntry(
    val id: String,
    val versionNumber: Int,
    val parentId: String?,
    val name: String,
    val note: String,
    val branch: String,
    val createdAtMs: Long,
    val isAuto: Boolean,
    val isPinned: Boolean,
    val gridColumns: Int,
    val gridRows: Int,
    val hotseatCount: Int,
    val screenCount: Int,
    val itemCount: Int,
    val folderCount: Int,
    val widgetCount: Int,
    val fileName: String,
    val sizeBytes: Long,
    val items: List<SnapshotItemRecord>,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("versionNumber", versionNumber)
        put("parentId", parentId ?: JSONObject.NULL)
        put("name", name)
        put("note", note)
        put("branch", branch)
        put("createdAtMs", createdAtMs)
        put("isAuto", isAuto)
        put("isPinned", isPinned)
        put("gridColumns", gridColumns)
        put("gridRows", gridRows)
        put("hotseatCount", hotseatCount)
        put("screenCount", screenCount)
        put("itemCount", itemCount)
        put("folderCount", folderCount)
        put("widgetCount", widgetCount)
        put("fileName", fileName)
        put("sizeBytes", sizeBytes)
        put(
            "items",
            JSONArray().apply {
                items.forEach { put(it.toJson()) }
            },
        )
    }

    companion object {
        fun fromJson(obj: JSONObject): LayoutSnapshotEntry {
            val itemsArr = obj.optJSONArray("items")
            val parsedItems = buildList {
                if (itemsArr != null) {
                    for (i in 0 until itemsArr.length()) {
                        add(SnapshotItemRecord.fromJson(itemsArr.getJSONObject(i)))
                    }
                }
            }
            return LayoutSnapshotEntry(
                id = obj.getString("id"),
                versionNumber = obj.optInt("versionNumber", 1),
                parentId = obj.optString("parentId", "").takeIf { it.isNotEmpty() && it != "null" },
                name = obj.optString("name", ""),
                note = obj.optString("note", ""),
                branch = obj.optString("branch", LayoutSnapshotManager.DEFAULT_BRANCH).ifBlank { LayoutSnapshotManager.DEFAULT_BRANCH },
                createdAtMs = obj.optLong("createdAtMs", 0L),
                isAuto = obj.optBoolean("isAuto", false),
                isPinned = obj.optBoolean("isPinned", false),
                gridColumns = obj.optInt("gridColumns", 0),
                gridRows = obj.optInt("gridRows", 0),
                hotseatCount = obj.optInt("hotseatCount", 0),
                screenCount = obj.optInt("screenCount", 0),
                itemCount = obj.optInt("itemCount", 0),
                folderCount = obj.optInt("folderCount", 0),
                widgetCount = obj.optInt("widgetCount", 0),
                fileName = obj.optString("fileName", ""),
                sizeBytes = obj.optLong("sizeBytes", 0L),
                items = parsedItems,
            )
        }
    }
}

data class LayoutSnapshotIndex(
    val activeSnapshotId: String?,
    val nextVersionNumber: Int,
    val snapshots: List<LayoutSnapshotEntry>,
)

data class SnapshotDiff(
    val baseGrid: String,
    val targetGrid: String,
    val gridChanged: Boolean,
    val screenDelta: Int,
    val added: List<SnapshotItemRecord>,
    val removed: List<SnapshotItemRecord>,
    val changed: List<String>,
) {
    val isIdentical: Boolean
        get() = !gridChanged && screenDelta == 0 && added.isEmpty() && removed.isEmpty() && changed.isEmpty()
}

private data class LiveLayoutStats(
    val screenCount: Int,
    val itemCount: Int,
    val folderCount: Int,
    val widgetCount: Int,
    val items: List<SnapshotItemRecord>,
)

object LayoutSnapshotManager {
    private const val TAG = "LayoutSnapshotManager"
    private const val SNAPSHOTS_DIR_NAME = "layout_snapshots"
    private const val INDEX_FILE_NAME = "index.json"
    private const val MAX_AUTO_SNAPSHOTS = 20
    const val DEFAULT_BRANCH = "main"

    private fun snapshotsDir(context: Context): File = File(context.filesDir, SNAPSHOTS_DIR_NAME).apply {
        if (!exists()) mkdirs()
    }

    private fun indexFile(context: Context): File = File(snapshotsDir(context), INDEX_FILE_NAME)

    fun loadIndexSync(context: Context): LayoutSnapshotIndex {
        val file = indexFile(context)
        if (!file.exists()) {
            return LayoutSnapshotIndex(activeSnapshotId = null, nextVersionNumber = 1, snapshots = emptyList())
        }
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val arr = root.optJSONArray("snapshots") ?: JSONArray()
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val entry = LayoutSnapshotEntry.fromJson(arr.getJSONObject(i))
                    if (File(snapshotsDir(context), entry.fileName).exists()) {
                        add(entry)
                    }
                }
            }.sortedByDescending { it.createdAtMs }
            val maxVer = list.maxOfOrNull { it.versionNumber } ?: 0
            LayoutSnapshotIndex(
                activeSnapshotId = root.optString("activeSnapshotId", "").takeIf { it.isNotEmpty() && it != "null" },
                nextVersionNumber = root.optInt("nextVersionNumber", maxVer + 1).coerceAtLeast(maxVer + 1),
                snapshots = list,
            )
        }.getOrElse {
            Log.e(TAG, "Failed to parse snapshot index", it)
            LayoutSnapshotIndex(activeSnapshotId = null, nextVersionNumber = 1, snapshots = emptyList())
        }
    }

    suspend fun loadIndex(context: Context): LayoutSnapshotIndex = withContext(Dispatchers.IO) {
        loadIndexSync(context)
    }

    private fun saveIndexSync(context: Context, index: LayoutSnapshotIndex) {
        val dir = snapshotsDir(context)
        val tmp = File(dir, "$INDEX_FILE_NAME.tmp")
        val target = indexFile(context)
        val root = JSONObject().apply {
            put("activeSnapshotId", index.activeSnapshotId ?: JSONObject.NULL)
            put("nextVersionNumber", index.nextVersionNumber)
            put(
                "snapshots",
                JSONArray().apply {
                    index.snapshots.forEach { put(it.toJson()) }
                },
            )
        }
        tmp.writeText(root.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(root.toString(2), Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun readLayoutStatsFromDb(dbFile: File): LiveLayoutStats {
        if (!dbFile.exists()) {
            return LiveLayoutStats(0, 0, 0, 0, emptyList())
        }
        return runCatching {
            SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                val screens = mutableSetOf<Int>()
                var folderCount = 0
                var widgetCount = 0
                val items = mutableListOf<SnapshotItemRecord>()
                val cols = arrayOf(
                    LauncherSettings.Favorites.TITLE,
                    LauncherSettings.Favorites.INTENT,
                    LauncherSettings.Favorites.ITEM_TYPE,
                    LauncherSettings.Favorites.CONTAINER,
                    LauncherSettings.Favorites.SCREEN,
                    LauncherSettings.Favorites.CELLX,
                    LauncherSettings.Favorites.CELLY,
                    LauncherSettings.Favorites.SPANX,
                    LauncherSettings.Favorites.SPANY,
                    LauncherSettings.Favorites.APPWIDGET_PROVIDER,
                )
                db.query(
                    LauncherSettings.Favorites.TABLE_NAME,
                    cols,
                    null,
                    null,
                    null,
                    null,
                    null,
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val title = cursor.getString(0).orEmpty()
                        val intent = cursor.getString(1).orEmpty()
                        val itemType = cursor.getInt(2)
                        val container = cursor.getInt(3)
                        val screen = cursor.getInt(4)
                        val cellX = cursor.getInt(5)
                        val cellY = cursor.getInt(6)
                        val spanX = cursor.getInt(7).coerceAtLeast(1)
                        val spanY = cursor.getInt(8).coerceAtLeast(1)
                        val provider = cursor.getString(9).orEmpty()

                        if (container == LauncherSettings.Favorites.CONTAINER_DESKTOP) {
                            screens.add(screen)
                        }
                        if (itemType == LauncherSettings.Favorites.ITEM_TYPE_FOLDER) {
                            folderCount++
                        } else if (
                            itemType == LauncherSettings.Favorites.ITEM_TYPE_APPWIDGET ||
                            itemType == LauncherSettings.Favorites.ITEM_TYPE_CUSTOM_APPWIDGET
                        ) {
                            widgetCount++
                        }

                        if (
                            container == LauncherSettings.Favorites.CONTAINER_DESKTOP ||
                            container == LauncherSettings.Favorites.CONTAINER_HOTSEAT
                        ) {
                            val stableKey = when {
                                provider.isNotBlank() -> "w:$provider"
                                intent.isNotBlank() -> "i:${intent.substringAfter("component=").substringBefore(";")}"
                                itemType == LauncherSettings.Favorites.ITEM_TYPE_FOLDER -> "f:$title@$screen:$cellX,$cellY"
                                else -> "t:$itemType:$title"
                            }
                            items.add(
                                SnapshotItemRecord(
                                    key = stableKey,
                                    title = title.ifBlank {
                                        if (itemType == LauncherSettings.Favorites.ITEM_TYPE_FOLDER) {
                                            "文件夹"
                                        } else if (provider.isNotBlank()) {
                                            provider.substringAfterLast('/')
                                        } else {
                                            "项目"
                                        }
                                    },
                                    itemType = itemType,
                                    container = container,
                                    screen = screen,
                                    cellX = cellX,
                                    cellY = cellY,
                                    spanX = spanX,
                                    spanY = spanY,
                                ),
                            )
                        }
                    }
                }
                LiveLayoutStats(
                    screenCount = screens.size,
                    itemCount = items.size,
                    folderCount = folderCount,
                    widgetCount = widgetCount,
                    items = items,
                )
            }
        }.getOrElse {
            Log.e(TAG, "Failed reading layout stats from ${dbFile.name}", it)
            LiveLayoutStats(0, 0, 0, 0, emptyList())
        }
    }

    suspend fun captureSnapshot(
        context: Context,
        name: String,
        note: String = "",
        branch: String = DEFAULT_BRANCH,
        isAuto: Boolean = false,
    ): LayoutSnapshotEntry = withContext(Dispatchers.IO) {
        val idp = LauncherAppState.getIDP(context)
        val dbFile = context.getDatabasePath(idp.dbFile)
        val stats = readLayoutStatsFromDb(dbFile)
        val now = System.currentTimeMillis()
        val id = "snap_${now}_${UUID.randomUUID().toString().take(6)}"
        val fileName = "$id.lawnchairbackup"
        val targetFile = File(snapshotsDir(context), fileName)
        val placeholder = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        try {
            LawnchairBackup.create(
                context = context,
                contents = LawnchairBackup.INCLUDE_LAYOUT_AND_SETTINGS,
                screenshotBitmap = placeholder,
                fileUri = Uri.fromFile(targetFile),
            )
        } finally {
            placeholder.recycle()
        }

        val currentIndex = loadIndexSync(context)
        val versionNum = currentIndex.nextVersionNumber
        val cleanBranch = branch.trim().ifBlank { DEFAULT_BRANCH }
        val cleanName = name.trim().ifBlank { "v$versionNum" }
        val entry = LayoutSnapshotEntry(
            id = id,
            versionNumber = versionNum,
            parentId = currentIndex.activeSnapshotId,
            name = cleanName,
            note = note.trim(),
            branch = cleanBranch,
            createdAtMs = now,
            isAuto = isAuto,
            isPinned = false,
            gridColumns = idp.numColumns,
            gridRows = idp.numRows,
            hotseatCount = idp.numShownHotseatIcons,
            screenCount = stats.screenCount,
            itemCount = stats.itemCount,
            folderCount = stats.folderCount,
            widgetCount = stats.widgetCount,
            fileName = fileName,
            sizeBytes = targetFile.length(),
            items = stats.items,
        )

        val updated = (listOf(entry) + currentIndex.snapshots).let { all ->
            pruneAutoSnapshots(context, all)
        }
        saveIndexSync(
            context,
            LayoutSnapshotIndex(
                activeSnapshotId = entry.id,
                nextVersionNumber = versionNum + 1,
                snapshots = updated,
            ),
        )
        entry
    }

    suspend fun captureAutoSnapshotIfEnabled(context: Context, reason: String) {
        val enabled = runCatching {
            PreferenceManager2.getInstance(context).autoLayoutSnapshot.firstBlocking()
        }.getOrDefault(true)
        if (!enabled) return
        runCatching {
            captureSnapshot(
                context = context,
                name = reason,
                note = "自动保存",
                branch = DEFAULT_BRANCH,
                isAuto = true,
            )
        }.onFailure {
            Log.e(TAG, "Auto snapshot failed for: $reason", it)
        }
    }

    private fun pruneAutoSnapshots(
        context: Context,
        snapshots: List<LayoutSnapshotEntry>,
    ): List<LayoutSnapshotEntry> {
        val autoUnpinned = snapshots.filter { it.isAuto && !it.isPinned }
        if (autoUnpinned.size <= MAX_AUTO_SNAPSHOTS) return snapshots
        val toRemoveIds = autoUnpinned
            .sortedByDescending { it.createdAtMs }
            .drop(MAX_AUTO_SNAPSHOTS)
            .map { it.id }
            .toSet()
        snapshots.filter { it.id in toRemoveIds }.forEach {
            File(snapshotsDir(context), it.fileName).delete()
        }
        return snapshots.filterNot { it.id in toRemoveIds }
    }

    suspend fun restoreSnapshot(
        context: Context,
        snapshotId: String,
        autoBackupBeforeRestore: Boolean = true,
    ) {
        val currentIndex = loadIndex(context)
        val target = currentIndex.snapshots.firstOrNull { it.id == snapshotId }
            ?: error("Snapshot not found: $snapshotId")
        val targetFile = File(snapshotsDir(context), target.fileName)
        check(targetFile.exists()) { "Snapshot file missing: ${target.fileName}" }

        if (autoBackupBeforeRestore) {
            runCatching {
                captureSnapshot(
                    context = context,
                    name = "回滚至 v${target.versionNumber} 前自动快照",
                    note = "恢复「${target.name}」前自动留档",
                    branch = target.branch,
                    isAuto = true,
                )
            }
        }

        val backup = LawnchairBackup(context, Uri.fromFile(targetFile))
        backup.readInfoAndPreview()
        backup.restore(LawnchairBackup.INCLUDE_LAYOUT_AND_SETTINGS)

        withContext(Dispatchers.IO) {
            val latest = loadIndexSync(context)
            saveIndexSync(context, latest.copy(activeSnapshotId = target.id))
        }
        restartLauncher(context)
    }

    suspend fun diffWithCurrent(context: Context, snapshotId: String): SnapshotDiff = withContext(Dispatchers.IO) {
        val index = loadIndexSync(context)
        val snap = index.snapshots.firstOrNull { it.id == snapshotId }
            ?: error("Snapshot not found: $snapshotId")
        val idp = LauncherAppState.getIDP(context)
        val liveStats = readLayoutStatsFromDb(context.getDatabasePath(idp.dbFile))
        computeDiff(
            baseGrid = "${snap.gridColumns}×${snap.gridRows}",
            targetGrid = "${idp.numColumns}×${idp.numRows}",
            baseScreens = snap.screenCount,
            targetScreens = liveStats.screenCount,
            baseItems = snap.items,
            targetItems = liveStats.items,
        )
    }

    private fun computeDiff(
        baseGrid: String,
        targetGrid: String,
        baseScreens: Int,
        targetScreens: Int,
        baseItems: List<SnapshotItemRecord>,
        targetItems: List<SnapshotItemRecord>,
    ): SnapshotDiff {
        val baseMap = baseItems.associateBy { it.key }
        val targetMap = targetItems.associateBy { it.key }

        val added = targetItems.filter { it.key !in baseMap }
        val removed = baseItems.filter { it.key !in targetMap }
        val changed = mutableListOf<String>()

        targetItems.forEach { cur ->
            val prev = baseMap[cur.key] ?: return@forEach
            val moved = prev.screen != cur.screen || prev.cellX != cur.cellX || prev.cellY != cur.cellY || prev.container != cur.container
            val resized = prev.spanX != cur.spanX || prev.spanY != cur.spanY
            if (moved || resized) {
                val detail = buildString {
                    append(cur.title)
                    if (resized) {
                        append(" (${prev.spanX}×${prev.spanY} → ${cur.spanX}×${cur.spanY})")
                    }
                    if (moved) {
                        append(" [P${prev.screen + 1}(${prev.cellX},${prev.cellY}) → P${cur.screen + 1}(${cur.cellX},${cur.cellY})]")
                    }
                }
                changed.add(detail)
            }
        }

        return SnapshotDiff(
            baseGrid = baseGrid,
            targetGrid = targetGrid,
            gridChanged = baseGrid != targetGrid,
            screenDelta = targetScreens - baseScreens,
            added = added,
            removed = removed,
            changed = changed,
        )
    }

    suspend fun updateMetadata(
        context: Context,
        snapshotId: String,
        name: String,
        note: String,
        branch: String,
    ): LayoutSnapshotIndex = withContext(Dispatchers.IO) {
        val current = loadIndexSync(context)
        val updated = current.copy(
            snapshots = current.snapshots.map {
                if (it.id == snapshotId) {
                    it.copy(
                        name = name.trim().ifBlank { it.name },
                        note = note.trim(),
                        branch = branch.trim().ifBlank { DEFAULT_BRANCH },
                    )
                } else {
                    it
                }
            },
        )
        saveIndexSync(context, updated)
        updated
    }

    suspend fun togglePin(context: Context, snapshotId: String): LayoutSnapshotIndex = withContext(Dispatchers.IO) {
        val current = loadIndexSync(context)
        val updated = current.copy(
            snapshots = current.snapshots.map {
                if (it.id == snapshotId) it.copy(isPinned = !it.isPinned) else it
            },
        )
        saveIndexSync(context, updated)
        updated
    }

    suspend fun deleteSnapshot(context: Context, snapshotId: String): LayoutSnapshotIndex = withContext(Dispatchers.IO) {
        val current = loadIndexSync(context)
        val target = current.snapshots.firstOrNull { it.id == snapshotId }
        if (target != null) {
            File(snapshotsDir(context), target.fileName).delete()
        }
        val remaining = current.snapshots.filterNot { it.id == snapshotId }
        val newActive = if (current.activeSnapshotId == snapshotId) null else current.activeSnapshotId
        val updated = current.copy(activeSnapshotId = newActive, snapshots = remaining)
        saveIndexSync(context, updated)
        updated
    }

    suspend fun exportSnapshot(context: Context, snapshotId: String, destUri: Uri) = withContext(Dispatchers.IO) {
        val current = loadIndexSync(context)
        val target = current.snapshots.firstOrNull { it.id == snapshotId }
            ?: error("Snapshot not found: $snapshotId")
        val sourceFile = File(snapshotsDir(context), target.fileName)
        context.contentResolver.openOutputStream(destUri)?.use { out ->
            sourceFile.inputStream().use { input -> input.copyTo(out) }
        } ?: error("Cannot open destination URI")
    }

    suspend fun importSnapshot(
        context: Context,
        sourceUri: Uri,
        name: String,
        branch: String = DEFAULT_BRANCH,
    ): LayoutSnapshotEntry = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val id = "snap_${now}_${UUID.randomUUID().toString().take(6)}"
        val fileName = "$id.lawnchairbackup"
        val targetFile = File(snapshotsDir(context), fileName)

        context.contentResolver.openInputStream(sourceUri)?.use { input ->
            FileOutputStream(targetFile).use { out -> input.copyTo(out) }
        } ?: error("Cannot read source URI")

        var cols = 0
        var rows = 0
        var hotseat = 0
        var stats = LiveLayoutStats(0, 0, 0, 0, emptyList())
        val tmpDb = File(context.cacheDir, "import_$id.db")
        try {
            ZipInputStream(targetFile.inputStream().buffered()).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    when (entry.name) {
                        LawnchairBackup.INFO_FILE_NAME -> {
                            val info = BackupInfo.newBuilder().mergeFrom(zis).build()
                            val dims = info.gridState.gridSize.split(',')
                            cols = dims.getOrNull(0)?.toIntOrNull() ?: 0
                            rows = dims.getOrNull(1)?.toIntOrNull() ?: 0
                            hotseat = info.gridState.hotseatCount
                        }

                        LawnchairBackup.LAUNCHER_DB_FILE_NAME -> {
                            FileOutputStream(tmpDb).use { out -> zis.copyTo(out) }
                        }
                    }
                }
            }
            if (tmpDb.exists()) {
                stats = readLayoutStatsFromDb(tmpDb)
            }
        } finally {
            tmpDb.delete()
        }

        val currentIndex = loadIndexSync(context)
        val versionNum = currentIndex.nextVersionNumber
        val entry = LayoutSnapshotEntry(
            id = id,
            versionNumber = versionNum,
            parentId = currentIndex.activeSnapshotId,
            name = name.trim().ifBlank { "导入快照 v$versionNum" },
            note = "外部导入",
            branch = branch.trim().ifBlank { DEFAULT_BRANCH },
            createdAtMs = now,
            isAuto = false,
            isPinned = false,
            gridColumns = cols,
            gridRows = rows,
            hotseatCount = hotseat,
            screenCount = stats.screenCount,
            itemCount = stats.itemCount,
            folderCount = stats.folderCount,
            widgetCount = stats.widgetCount,
            fileName = fileName,
            sizeBytes = targetFile.length(),
            items = stats.items,
        )
        saveIndexSync(
            context,
            LayoutSnapshotIndex(
                activeSnapshotId = currentIndex.activeSnapshotId,
                nextVersionNumber = versionNum + 1,
                snapshots = listOf(entry) + currentIndex.snapshots,
            ),
        )
        entry
    }
}
