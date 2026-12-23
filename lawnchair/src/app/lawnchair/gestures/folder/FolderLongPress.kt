package app.lawnchair.gestures.folder

import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import android.widget.ImageView
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.lawnchair.folder.FolderResizeFrame
import app.lawnchair.folder.LargeFolderController
import app.lawnchair.override.CustomizeFolderDialog
import app.lawnchair.views.ComposeBottomSheet
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.DropTarget
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.dragndrop.DragOptions
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.logging.StatsLogManager
import com.android.launcher3.model.data.FolderInfo
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.WorkspaceItemInfo
import com.android.launcher3.views.OptionsPopupView

object FolderLongPress {

    fun startLongPressAction(folderIcon: FolderIcon): DragOptions.PreDragCondition? {
        val folderInfo = folderIcon.mInfo
        if (folderInfo.container == ItemInfo.NO_ID) return null

        val launcher = Launcher.getLauncher(folderIcon.context)
        val bounds = Rect()
        launcher.dragLayer.getDescendantRectRelativeToSelf(folderIcon, bounds)

        val options = mutableListOf<OptionsPopupView.OptionItem>()

        if (LargeFolderController.canResize(folderIcon)) {
            val maxSpan = LargeFolderController.getMaxSpan(folderIcon)
            val nextX = (folderInfo.spanX + 1).coerceAtMost(maxSpan.x)
            val nextY = (folderInfo.spanY + 1).coerceAtMost(maxSpan.y)

            // 1. Free 4-edge drag resize frame
            options += OptionsPopupView.OptionItem(
                launcher,
                R.string.large_folder_drag_resize,
                R.drawable.ic_folder_enlarge,
                StatsLogManager.LauncherEvent.IGNORE,
            ) {
                FolderResizeFrame.show(launcher, folderIcon)
                true
            }

            // 2. Quick 1-tap enlarge / shrink
            if (nextX > folderInfo.spanX || nextY > folderInfo.spanY) {
                options += OptionsPopupView.OptionItem(
                    launcher,
                    R.string.large_folder_enlarge,
                    R.drawable.ic_folder_enlarge,
                    StatsLogManager.LauncherEvent.IGNORE,
                ) {
                    AbstractFloatingView.closeAllOpenViews(launcher)
                    LargeFolderController.resize(launcher, folderIcon, nextX, nextY)
                    true
                }
            }
            if (folderInfo.spanX > 1 || folderInfo.spanY > 1) {
                val prevX = (folderInfo.spanX - 1).coerceAtLeast(1)
                val prevY = (folderInfo.spanY - 1).coerceAtLeast(1)
                options += OptionsPopupView.OptionItem(
                    launcher,
                    R.string.large_folder_shrink,
                    R.drawable.ic_folder_shrink,
                    StatsLogManager.LauncherEvent.IGNORE,
                ) {
                    AbstractFloatingView.closeAllOpenViews(launcher)
                    LargeFolderController.resize(launcher, folderIcon, prevX, prevY)
                    true
                }
            }

            // 3. Direct 1-tap toggle for large folder inner scrolling
            if (folderIcon.isLargeFolderMode) {
                val isScroll = folderInfo.hasOption(FolderInfo.FLAG_LARGE_FOLDER_SCROLL)
                options += OptionsPopupView.OptionItem(
                    launcher,
                    if (isScroll) {
                        R.string.large_folder_quick_toggle_fixed
                    } else {
                        R.string.large_folder_quick_toggle_scroll
                    },
                    R.drawable.ic_setting,
                    StatsLogManager.LauncherEvent.IGNORE,
                ) {
                    AbstractFloatingView.closeAllOpenViews(launcher)
                    folderInfo.setOption(
                        FolderInfo.FLAG_LARGE_FOLDER_SCROLL,
                        !isScroll,
                        launcher.modelWriter,
                    )
                    folderIcon.onLargeFolderSpanChanged()
                    true
                }
            }

            // 4. Direct folder settings sheet (tile size, inner grid, scroll, direction, scrollbar)
            options += OptionsPopupView.OptionItem(
                launcher,
                R.string.large_folder_settings,
                R.drawable.ic_setting,
                StatsLogManager.LauncherEvent.IGNORE,
            ) {
                AbstractFloatingView.closeAllOpenViews(launcher)
                LargeFolderController.showSettings(launcher, folderIcon)
                true
            }
        }

        // 5. 1-tap sort folder apps alphabetically
        if (folderInfo.getContents().size > 1) {
            options += OptionsPopupView.OptionItem(
                launcher,
                R.string.folder_sort_by_name,
                R.drawable.ic_edit,
                StatsLogManager.LauncherEvent.IGNORE,
            ) {
                AbstractFloatingView.closeAllOpenViews(launcher)
                val sorted = folderInfo.getContents().sortedBy {
                    (it.title?.toString() ?: "").lowercase()
                }
                sorted.forEachIndexed { index, item ->
                    item.rank = index
                    launcher.modelWriter.updateItemInDatabase(item)
                }
                folderInfo.getContents().clear()
                folderInfo.getContents().addAll(sorted)
                folderIcon.onLargeFolderSpanChanged()
                folderIcon.onItemsChanged(false)
                true
            }
        }

        // 6. Customize folder (name & cover mode)
        options += OptionsPopupView.OptionItem(
            launcher,
            R.string.action_customize,
            R.drawable.ic_edit,
            StatsLogManager.LauncherEvent.IGNORE,
        ) {
            AbstractFloatingView.closeAllOpenViews(launcher)
            ComposeBottomSheet.show(
                context = launcher,
            ) {
                var title by remember { mutableStateOf(folderInfo.title?.toString() ?: "") }
                var coverMode by remember { mutableStateOf(FolderCoverMode.isEnabled(folderInfo)) }
                val icon = remember(coverMode) {
                    val folderSize = launcher.deviceProfile.folderIconSizePx
                    val outObj = Array<Any?>(1) { null }
                    if (coverMode) {
                        val coverItem = folderIcon.mInfo.getContents().firstOrNull() as? WorkspaceItemInfo
                        coverItem?.newIcon(launcher)
                    } else {
                        Utilities.loadFullDrawableWithoutTheme(launcher, folderInfo, folderSize, folderSize, outObj)
                    }
                }

                DisposableEffect(Unit) {
                    onDispose {
                        if (title != (folderInfo.title?.toString() ?: "")) {
                            folderInfo.setTitle(title, launcher.modelWriter)
                            folderIcon.onTitleChanged(title)
                            folderIcon.folder?.reapplyItemInfo()
                        }
                    }
                }

                CustomizeFolderDialog(
                    icon = {
                        AndroidView(
                            factory = { context ->
                                ImageView(context).apply {
                                    scaleType = ImageView.ScaleType.FIT_CENTER
                                }
                            },
                            update = { imageView ->
                                imageView.setImageDrawable(
                                    if (icon is AdaptiveIconDrawable) {
                                        LayerDrawable(
                                            arrayOf(
                                                icon.background,
                                                icon.foreground,
                                            ),
                                        )
                                    } else {
                                        icon
                                    },
                                )
                            },
                            modifier = Modifier.size(54.dp),
                        )
                    },
                    title = title,
                    coverMode = coverMode,
                    onTitleChange = { title = it },
                    onCoverModeChange = {
                        coverMode = it
                        folderInfo.setOption(FolderInfo.FLAG_COVER_MODE, it, launcher.modelWriter)
                        folderIcon.updateCoverMode()
                    },
                )
            }
            true
        }

        val popup = OptionsPopupView.show<Launcher>(
            launcher,
            RectF(bounds),
            options,
            true,
        ) ?: return null

        val threshold = folderIcon.resources.getDimensionPixelSize(R.dimen.deep_shortcuts_start_drag_threshold)
        return object : DragOptions.PreDragCondition {
            override fun shouldStartDrag(distanceDragged: Double) = distanceDragged > threshold

            override fun onPreDragStart(dragObject: DropTarget.DragObject) {
                folderIcon.setIconVisible(false)
            }

            override fun onPreDragEnd(dragObject: DropTarget.DragObject, dragStarted: Boolean) {
                folderIcon.setIconVisible(true)
                if (dragStarted) {
                    popup.close(true)
                } else {
                    folderIcon.visibility = View.VISIBLE
                }
            }
        }
    }
}
