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

package app.lawnchair.folder

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ViewGroup
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.celllayout.CellLayoutLayoutParams
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.util.Themes
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Interactive 4-edge drag resize overlay for desktop folders (similar to widget resize frame),
 * allowing users to drag any edge handle to resize a folder between 1x1 and 4x4 cells directly
 * on the workspace.
 */
@SuppressLint("ViewConstructor")
class FolderResizeFrame(
    private val launcher: Launcher,
    private val folderIcon: FolderIcon,
    private val cellLayout: CellLayout,
) : AbstractFloatingView(launcher, null) {

    private val density = resources.displayMetrics.density
    private val handleTouchSlop = 28f * density
    private val handleRadius = 8f * density
    private val cornerRadius = 18f * density

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        color = Themes.getColorAccent(launcher)
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = (Themes.getColorAccent(launcher) and 0x00FFFFFF) or 0x22000000
    }

    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Themes.getColorAccent(launcher)
    }

    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.WHITE
    }

    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xCC1C1C1E.toInt()
    }

    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13f * density
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val frameRect = RectF()
    private val baseRect = RectF()
    private val maxSpan = LargeFolderController.getMaxSpan(folderIcon)

    private var activeEdge = EDGE_NONE
    private var downX = 0f
    private var downY = 0f
    private var curSpanX = folderIcon.mInfo.spanX.coerceAtLeast(1)
    private var curSpanY = folderIcon.mInfo.spanY.coerceAtLeast(1)
    private var cellStepX = 1f
    private var cellStepY = 1f

    init {
        setWillNotDraw(false)
        syncBoundsFromIcon()
    }

    private fun syncBoundsFromIcon() {
        val r = Rect()
        launcher.dragLayer.getDescendantRectRelativeToSelf(folderIcon, r)
        baseRect.set(r)
        frameRect.set(r)
        curSpanX = folderIcon.mInfo.spanX.coerceAtLeast(1)
        curSpanY = folderIcon.mInfo.spanY.coerceAtLeast(1)
        cellStepX = (baseRect.width() / curSpanX).coerceAtLeast(48f * density)
        cellStepY = (baseRect.height() / curSpanY).coerceAtLeast(48f * density)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRoundRect(frameRect, cornerRadius, cornerRadius, fillPaint)
        canvas.drawRoundRect(frameRect, cornerRadius, cornerRadius, borderPaint)

        // Draw 4 edge handles
        val cx = frameRect.centerX()
        val cy = frameRect.centerY()
        drawHandle(canvas, frameRect.left, cy)
        drawHandle(canvas, frameRect.right, cy)
        drawHandle(canvas, cx, frameRect.top)
        drawHandle(canvas, cx, frameRect.bottom)

        // Draw live span badge (e.g. "2 × 2")
        val label = "$curSpanX × $curSpanY"
        val tw = badgeTextPaint.measureText(label)
        val padH = 10f * density
        val padV = 5f * density
        val badgeH = badgeTextPaint.textSize + padV * 2
        val badgeTop = (frameRect.top - badgeH - 8f * density).coerceAtLeast(8f * density)
        val badgeRect = RectF(
            cx - tw / 2f - padH,
            badgeTop,
            cx + tw / 2f + padH,
            badgeTop + badgeH,
        )
        canvas.drawRoundRect(badgeRect, badgeH / 2f, badgeH / 2f, badgeBgPaint)
        val textY = badgeRect.centerY() - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f
        canvas.drawText(label, cx, textY, badgeTextPaint)
    }

    private fun drawHandle(canvas: Canvas, x: Float, y: Float) {
        canvas.drawCircle(x, y, handleRadius, handlePaint)
        canvas.drawCircle(x, y, handleRadius, handleStrokePaint)
    }

    private fun hitTestEdge(x: Float, y: Float): Int {
        val nearLeft = abs(x - frameRect.left) <= handleTouchSlop &&
            y >= frameRect.top - handleTouchSlop && y <= frameRect.bottom + handleTouchSlop
        val nearRight = abs(x - frameRect.right) <= handleTouchSlop &&
            y >= frameRect.top - handleTouchSlop && y <= frameRect.bottom + handleTouchSlop
        val nearTop = abs(y - frameRect.top) <= handleTouchSlop &&
            x >= frameRect.left - handleTouchSlop && x <= frameRect.right + handleTouchSlop
        val nearBottom = abs(y - frameRect.bottom) <= handleTouchSlop &&
            x >= frameRect.left - handleTouchSlop && x <= frameRect.right + handleTouchSlop

        return when {
            nearRight -> EDGE_RIGHT
            nearBottom -> EDGE_BOTTOM
            nearLeft -> EDGE_LEFT
            nearTop -> EDGE_TOP
            else -> EDGE_NONE
        }
    }

    override fun onControllerInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.action == MotionEvent.ACTION_DOWN) {
            val edge = hitTestEdge(ev.x, ev.y)
            if (edge != EDGE_NONE) {
                activeEdge = edge
                downX = ev.x
                downY = ev.y
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            if (!frameRect.contains(ev.x, ev.y)) {
                close(true)
                return false
            }
            return true
        }
        return activeEdge != EDGE_NONE
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onControllerTouchEvent(ev: MotionEvent): Boolean {
        when (ev.action) {
            MotionEvent.ACTION_DOWN -> {
                activeEdge = hitTestEdge(ev.x, ev.y)
                downX = ev.x
                downY = ev.y
                if (activeEdge == EDGE_NONE && !frameRect.contains(ev.x, ev.y)) {
                    close(true)
                    return false
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (activeEdge == EDGE_NONE) return true
                val dx = ev.x - downX
                val dy = ev.y - downY
                val origSpanX = folderIcon.mInfo.spanX.coerceAtLeast(1)
                val origSpanY = folderIcon.mInfo.spanY.coerceAtLeast(1)
                var targetSpanX = origSpanX
                var targetSpanY = origSpanY

                when (activeEdge) {
                    EDGE_RIGHT -> {
                        val deltaCells = (dx / cellStepX).roundToInt()
                        targetSpanX = (origSpanX + deltaCells).coerceIn(1, maxSpan.x)
                        frameRect.set(
                            baseRect.left,
                            baseRect.top,
                            baseRect.left + targetSpanX * cellStepX,
                            baseRect.bottom,
                        )
                    }

                    EDGE_LEFT -> {
                        val deltaCells = (-dx / cellStepX).roundToInt()
                        targetSpanX = (origSpanX + deltaCells).coerceIn(1, maxSpan.x)
                        frameRect.set(
                            baseRect.right - targetSpanX * cellStepX,
                            baseRect.top,
                            baseRect.right,
                            baseRect.bottom,
                        )
                    }

                    EDGE_BOTTOM -> {
                        val deltaCells = (dy / cellStepY).roundToInt()
                        targetSpanY = (origSpanY + deltaCells).coerceIn(1, maxSpan.y)
                        frameRect.set(
                            baseRect.left,
                            baseRect.top,
                            baseRect.right,
                            baseRect.top + targetSpanY * cellStepY,
                        )
                    }

                    EDGE_TOP -> {
                        val deltaCells = (-dy / cellStepY).roundToInt()
                        targetSpanY = (origSpanY + deltaCells).coerceIn(1, maxSpan.y)
                        frameRect.set(
                            baseRect.left,
                            baseRect.bottom - targetSpanY * cellStepY,
                            baseRect.right,
                            baseRect.bottom,
                        )
                    }
                }
                curSpanX = targetSpanX
                curSpanY = targetSpanY
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (activeEdge != EDGE_NONE) {
                    val targetX = curSpanX
                    val targetY = curSpanY
                    activeEdge = EDGE_NONE
                    if (targetX != folderIcon.mInfo.spanX || targetY != folderIcon.mInfo.spanY) {
                        LargeFolderController.resize(launcher, folderIcon, targetX, targetY)
                        post {
                            syncBoundsFromIcon()
                            invalidate()
                        }
                    } else {
                        syncBoundsFromIcon()
                        invalidate()
                    }
                }
                return true
            }
        }
        return true
    }

    override fun handleClose(animate: Boolean) {
        if (mIsOpen) {
            mIsOpen = false
            launcher.dragLayer.removeView(this)
        }
    }

    override fun isOfType(type: Int): Boolean = (type and TYPE_WIDGET_RESIZE_FRAME) != 0

    companion object {
        private const val EDGE_NONE = 0
        private const val EDGE_LEFT = 1
        private const val EDGE_RIGHT = 2
        private const val EDGE_TOP = 3
        private const val EDGE_BOTTOM = 4

        @JvmStatic
        fun show(launcher: Launcher, folderIcon: FolderIcon): Boolean {
            val cellLayout = folderIcon.parent?.parent as? CellLayout ?: return false
            if (folderIcon.layoutParams !is CellLayoutLayoutParams) return false
            closeAllOpenViews(launcher)
            val frame = FolderResizeFrame(launcher, folderIcon, cellLayout)
            frame.mIsOpen = true
            launcher.dragLayer.addView(
                frame,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            return true
        }
    }
}
