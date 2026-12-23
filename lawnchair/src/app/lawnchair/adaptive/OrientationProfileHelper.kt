/*
 * Copyright 2026 Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.adaptive

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * Copies and smart-transposes a Lawnchair layout SQLite database from one grid orientation
 * (e.g. 10x6 portrait) to another (e.g. 6x10 landscape) with zero overlap and full preservation
 * of large folder spans and decoupled inner-grid options bits.
 */
object OrientationProfileHelper {

    data class TransposeResult(
        val ok: Boolean,
        val targetDbName: String,
        val placedCount: Int,
        val screensUsed: Int,
        val error: String? = null,
    )

    private data class RowEntry(
        val id: Long,
        val values: ContentValues,
        val container: Int,
        val screen: Int,
        val cellX: Int,
        val cellY: Int,
        val spanX: Int,
        val spanY: Int,
        val itemType: Int,
    )

    fun transposeDatabase(
        context: Context,
        srcRows: Int,
        srcCols: Int,
        srcHotseat: Int,
        dstRows: Int,
        dstCols: Int,
        dstHotseat: Int,
    ): TransposeResult {
        val srcName = "launcher_${srcRows}_${srcCols}_$srcHotseat.db"
        val dstName = "launcher_${dstRows}_${dstCols}_$dstHotseat.db"
        if (srcName == dstName) {
            return TransposeResult(true, dstName, 0, 0)
        }
        val srcFile = context.getDatabasePath(srcName)
        val dstFile = context.getDatabasePath(dstName)
        if (!srcFile.exists()) {
            return TransposeResult(false, dstName, 0, 0, "Source DB missing: $srcName")
        }

        return try {
            dstFile.parentFile?.mkdirs()
            val tmpFile = File(dstFile.parentFile, "$dstName.tmp")
            srcFile.copyTo(tmpFile, overwrite = true)

            val db = SQLiteDatabase.openDatabase(tmpFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
            val result = db.use { database ->
                transposeFavoritesTable(database, dstRows, dstCols, dstName)
            }
            if (dstFile.exists()) dstFile.delete()
            tmpFile.renameTo(dstFile)
            result
        } catch (t: Throwable) {
            TransposeResult(false, dstName, 0, 0, t.message ?: t.javaClass.simpleName)
        }
    }

    private fun transposeFavoritesTable(
        db: SQLiteDatabase,
        dstRows: Int,
        dstCols: Int,
        dstName: String,
    ): TransposeResult {
        val entries = mutableListOf<RowEntry>()
        db.rawQuery("SELECT * FROM favorites ORDER BY screen ASC, cellY ASC, cellX ASC, rank ASC", null)
            .use { cursor ->
                val cols = cursor.columnNames
                while (cursor.moveToNext()) {
                    val cv = ContentValues()
                    for (i in cols.indices) {
                        val name = cols[i]
                        when (cursor.getType(i)) {
                            android.database.Cursor.FIELD_TYPE_INTEGER -> cv.put(name, cursor.getLong(i))
                            android.database.Cursor.FIELD_TYPE_FLOAT -> cv.put(name, cursor.getDouble(i))
                            android.database.Cursor.FIELD_TYPE_STRING -> cv.put(name, cursor.getString(i))
                            android.database.Cursor.FIELD_TYPE_BLOB -> cv.put(name, cursor.getBlob(i))
                            else -> cv.putNull(name)
                        }
                    }
                    entries += RowEntry(
                        id = cv.getAsLong("_id") ?: 0L,
                        values = cv,
                        container = cv.getAsInteger("container") ?: -100,
                        screen = cv.getAsInteger("screen") ?: 0,
                        cellX = cv.getAsInteger("cellX") ?: 0,
                        cellY = cv.getAsInteger("cellY") ?: 0,
                        spanX = max(1, cv.getAsInteger("spanX") ?: 1),
                        spanY = max(1, cv.getAsInteger("spanY") ?: 1),
                        itemType = cv.getAsInteger("itemType") ?: 0,
                    )
                }
            }

        val desktopItems = entries.filter { it.container == -100 }
        val nonDesktop = entries.filter { it.container != -100 }

        // Group by original screen and pack cleanly into target grid (reflowing overflow onto new screens).
        val occupancyByScreen = mutableMapOf<Int, Array<BooleanArray>>()
        fun gridFor(screenId: Int): Array<BooleanArray> = occupancyByScreen.getOrPut(screenId) {
            Array(dstRows) { BooleanArray(dstCols) }
        }

        fun canPlace(screenId: Int, x: Int, y: Int, sx: Int, sy: Int): Boolean {
            if (x < 0 || y < 0 || x + sx > dstCols || y + sy > dstRows) return false
            val grid = gridFor(screenId)
            for (dy in 0 until sy) {
                for (dx in 0 until sx) {
                    if (grid[y + dy][x + dx]) return false
                }
            }
            return true
        }

        fun markOccupied(screenId: Int, x: Int, y: Int, sx: Int, sy: Int) {
            val grid = gridFor(screenId)
            for (dy in 0 until sy) {
                for (dx in 0 until sx) {
                    grid[y + dy][x + dx] = true
                }
            }
        }

        var nextOverflowScreen = (desktopItems.maxOfOrNull { it.screen } ?: 0) + 1
        var placedCount = 0

        db.beginTransaction()
        try {
            db.delete("favorites", null, null)
            for (item in desktopItems) {
                val sx = min(item.spanX, dstCols)
                val sy = min(item.spanY, dstRows)
                var chosenScreen = item.screen
                var chosenX = -1
                var chosenY = -1

                // Try natural row-major packing on the same logical page first.
                val startScreen = item.screen
                for (y in 0..dstRows - sy) {
                    for (x in 0..dstCols - sx) {
                        if (canPlace(startScreen, x, y, sx, sy)) {
                            chosenX = x
                            chosenY = y
                            break
                        }
                    }
                    if (chosenX >= 0) break
                }

                // If same page is full, pack onto subsequent overflow pages until placed.
                if (chosenX < 0) {
                    var s = startScreen + 1
                    while (chosenX < 0) {
                        for (y in 0..dstRows - sy) {
                            for (x in 0..dstCols - sx) {
                                if (canPlace(s, x, y, sx, sy)) {
                                    chosenScreen = s
                                    chosenX = x
                                    chosenY = y
                                    break
                                }
                            }
                            if (chosenX >= 0) break
                        }
                        if (chosenX >= 0) {
                            if (s >= nextOverflowScreen) nextOverflowScreen = s + 1
                        } else {
                            s++
                        }
                    }
                }

                if (chosenX >= 0 && chosenY >= 0) {
                    markOccupied(chosenScreen, chosenX, chosenY, sx, sy)
                    val cv = ContentValues(item.values)
                    cv.put("screen", chosenScreen)
                    cv.put("cellX", chosenX)
                    cv.put("cellY", chosenY)
                    cv.put("spanX", sx)
                    cv.put("spanY", sy)
                    cv.put("modified", 0)
                    db.insert("favorites", null, cv)
                    placedCount++
                }
            }
            for (other in nonDesktop) {
                val cv = ContentValues(other.values)
                cv.put("modified", 0)
                db.insert("favorites", null, cv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        return TransposeResult(
            ok = true,
            targetDbName = dstName,
            placedCount = placedCount,
            screensUsed = occupancyByScreen.size,
        )
    }
}
