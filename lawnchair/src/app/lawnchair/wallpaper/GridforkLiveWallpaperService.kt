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

package app.lawnchair.wallpaper

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.SurfaceHolder
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Universal Live Wallpaper Engine built into Lawnchair Gridfork.
 * Supports ANY user-picked local media (MP4/WebM/MKV/MOV video, animated GIF/WebP, or wide
 * panoramic static image), with separate portrait/landscape media, parallax offset scrolling,
 * dim overlay, playback speed, mute, and automatic pause when hidden.
 */
class GridforkLiveWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = MediaWallpaperEngine()

    inner class MediaWallpaperEngine : Engine() {
        private val mainHandler = Handler(Looper.getMainLooper())
        private val prefs2 by lazy { PreferenceManager2.getInstance(applicationContext) }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        private var mediaPlayer: MediaPlayer? = null
        private var animatedDrawable: Drawable? = null
        private var staticBitmap: Bitmap? = null
        private var activeUriString: String = ""
        private var isVideoActive: Boolean = false
        private var isVisibleState: Boolean = false

        private var xOffset: Float = 0.5f
        private var yOffset: Float = 0.5f
        private var surfaceWidth: Int = 0
        private var surfaceHeight: Int = 0

        private val drawRunnable = object : Runnable {
            override fun run() {
                if (!isVisibleState) return
                renderImageFrame()
                if (animatedDrawable != null) {
                    mainHandler.postDelayed(this, 33L)
                }
            }
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            reloadMediaForCurrentState()
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            surfaceWidth = width
            surfaceHeight = height
            reloadMediaForCurrentState()
            if (!isVideoActive) {
                renderImageFrame()
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            isVisibleState = visible
            val pauseOnHidden = prefs2.liveWallpaperPauseOnHidden.firstCached()
            if (visible) {
                reloadMediaForCurrentState()
                mediaPlayer?.let {
                    if (!it.isPlaying) {
                        runCatching { it.start() }
                    }
                }
                if (!isVideoActive) {
                    (animatedDrawable as? AnimatedImageDrawable)?.start()
                    mainHandler.removeCallbacks(drawRunnable)
                    mainHandler.post(drawRunnable)
                }
            } else if (pauseOnHidden) {
                mediaPlayer?.let {
                    if (it.isPlaying) {
                        runCatching { it.pause() }
                    }
                }
                (animatedDrawable as? AnimatedImageDrawable)?.stop()
                mainHandler.removeCallbacks(drawRunnable)
            }
        }

        override fun onOffsetsChanged(
            xOffset: Float,
            yOffset: Float,
            xOffsetStep: Float,
            yOffsetStep: Float,
            xPixelOffset: Int,
            yPixelOffset: Int,
        ) {
            super.onOffsetsChanged(xOffset, yOffset, xOffsetStep, yOffsetStep, xPixelOffset, yPixelOffset)
            this.xOffset = xOffset.coerceIn(0f, 1f)
            this.yOffset = yOffset.coerceIn(0f, 1f)
            if (isVisibleState && !isVideoActive) {
                renderImageFrame()
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            super.onSurfaceDestroyed(holder)
            releaseAll()
        }

        override fun onDestroy() {
            super.onDestroy()
            releaseAll()
        }

        private fun resolveTargetUri(): String {
            val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
                (surfaceWidth > surfaceHeight && surfaceHeight > 0)
            val portrait = prefs2.liveWallpaperPortraitUri.firstCached()
            val landscape = prefs2.liveWallpaperLandscapeUri.firstCached()
            return if (isLandscape && landscape.isNotBlank()) landscape else portrait.ifBlank { landscape }
        }

        private fun reloadMediaForCurrentState() {
            val uriStr = resolveTargetUri()
            if (uriStr.isBlank()) {
                releaseAll()
                renderFallbackGradient()
                return
            }
            if (uriStr == activeUriString && (mediaPlayer != null || animatedDrawable != null || staticBitmap != null)) {
                applyVideoRuntimeOptions()
                return
            }
            releaseAll()
            activeUriString = uriStr
            val uri = Uri.parse(uriStr)
            val mime = runCatching { contentResolver.getType(uri) }.getOrNull().orEmpty()
            val looksLikeVideo = mime.startsWith("video/") ||
                uriStr.lowercase().let {
                    it.endsWith(".mp4") || it.endsWith(".webm") || it.endsWith(".mkv") || it.endsWith(".mov")
                }
            if (looksLikeVideo) {
                startVideo(uri)
            } else {
                loadImageOrAnimation(uri)
            }
        }

        private fun startVideo(uri: Uri) {
            val holder = surfaceHolder ?: return
            try {
                val player = MediaPlayer().apply {
                    setSurface(holder.surface)
                    setDataSource(applicationContext, uri)
                    isLooping = true
                    val mute = prefs2.liveWallpaperMute.firstCached()
                    setVolume(if (mute) 0f else 1f, if (mute) 0f else 1f)
                    setVideoScalingMode(resolveVideoScaleMode())
                    setOnPreparedListener { mp ->
                        applySpeed(mp)
                        if (isVisibleState || !prefs2.liveWallpaperPauseOnHidden.firstCached()) {
                            runCatching { mp.start() }
                        }
                    }
                    setOnErrorListener { _, what, extra ->
                        Log.e(TAG, "Video wallpaper error what=$what extra=$extra")
                        true
                    }
                    prepareAsync()
                }
                mediaPlayer = player
                isVideoActive = true
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to start video wallpaper: ${t.message}")
                isVideoActive = false
                renderFallbackGradient()
            }
        }

        private fun resolveVideoScaleMode(): Int = when (prefs2.liveWallpaperScaleMode.firstCached()) {
            "FIT" -> MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT
            else -> MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
        }

        private fun applyVideoRuntimeOptions() {
            val player = mediaPlayer ?: return
            val mute = prefs2.liveWallpaperMute.firstCached()
            runCatching { player.setVolume(if (mute) 0f else 1f, if (mute) 0f else 1f) }
            runCatching { player.setVideoScalingMode(resolveVideoScaleMode()) }
            applySpeed(player)
        }

        private fun applySpeed(player: MediaPlayer) {
            val speed = prefs2.liveWallpaperPlaybackSpeed.firstCached().coerceIn(0.25f, 2.0f)
            runCatching {
                player.playbackParams = PlaybackParams().setSpeed(speed)
            }
        }

        private fun loadImageOrAnimation(uri: Uri) {
            isVideoActive = false
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val source = ImageDecoder.createSource(contentResolver, uri)
                    val decoded = ImageDecoder.decodeDrawable(source) { decoder, _, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    }
                    if (decoded is AnimatedImageDrawable) {
                        animatedDrawable = decoded
                        decoded.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                        if (isVisibleState) decoded.start()
                        mainHandler.removeCallbacks(drawRunnable)
                        mainHandler.post(drawRunnable)
                        return
                    }
                }
                contentResolver.openInputStream(uri)?.use { stream ->
                    staticBitmap = BitmapFactory.decodeStream(stream)
                }
                renderImageFrame()
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to decode wallpaper media: ${t.message}")
                renderFallbackGradient()
            }
        }

        private fun renderImageFrame() {
            val holder = surfaceHolder ?: return
            val canvas = runCatching { holder.lockCanvas() }.getOrNull() ?: return
            try {
                canvas.drawColor(Color.BLACK)
                val cw = canvas.width.toFloat()
                val ch = canvas.height.toFloat()
                if (cw <= 0f || ch <= 0f) return

                val mode = prefs2.liveWallpaperScaleMode.firstCached()
                val anim = animatedDrawable
                val bmp = staticBitmap
                if (anim != null) {
                    val iw = max(1, anim.intrinsicWidth).toFloat()
                    val ih = max(1, anim.intrinsicHeight).toFloat()
                    val dst = computeDstRect(iw, ih, cw, ch, mode)
                    anim.bounds = Rect(
                        dst.left.roundToInt(),
                        dst.top.roundToInt(),
                        dst.right.roundToInt(),
                        dst.bottom.roundToInt(),
                    )
                    anim.draw(canvas)
                } else if (bmp != null && !bmp.isRecycled) {
                    val dst = computeDstRect(bmp.width.toFloat(), bmp.height.toFloat(), cw, ch, mode)
                    canvas.drawBitmap(bmp, null, dst, paint)
                } else {
                    drawFallbackGradient(canvas)
                }
                val dim = prefs2.liveWallpaperDim.firstCached().coerceIn(0f, 0.85f)
                if (dim > 0.001f) {
                    canvas.drawColor(Color.argb((dim * 255).roundToInt(), 0, 0, 0))
                }
            } finally {
                runCatching { holder.unlockCanvasAndPost(canvas) }
            }
        }

        private fun computeDstRect(
            srcW: Float,
            srcH: Float,
            dstW: Float,
            dstH: Float,
            mode: String,
        ): RectF {
            if (mode == "STRETCH") return RectF(0f, 0f, dstW, dstH)
            if (mode == "FIT") {
                val scale = minOf(dstW / srcW, dstH / srcH)
                val rw = srcW * scale
                val rh = srcH * scale
                val left = (dstW - rw) / 2f
                val top = (dstH - rh) / 2f
                return RectF(left, top, left + rw, top + rh)
            }
            // CROP or PANORAMA: cover canvas and pan horizontally by xOffset / vertically by yOffset.
            val scale = maxOf(dstW / srcW, dstH / srcH)
            val rw = srcW * scale
            val rh = srcH * scale
            val extraX = max(0f, rw - dstW)
            val extraY = max(0f, rh - dstH)
            val effX = if (mode == "PANORAMA") xOffset else 0.5f
            val effY = if (mode == "PANORAMA") yOffset else 0.5f
            val left = -extraX * effX
            val top = -extraY * effY
            return RectF(left, top, left + rw, top + rh)
        }

        private fun renderFallbackGradient() {
            val holder = surfaceHolder ?: return
            val canvas = runCatching { holder.lockCanvas() }.getOrNull() ?: return
            try {
                drawFallbackGradient(canvas)
            } finally {
                runCatching { holder.unlockCanvasAndPost(canvas) }
            }
        }

        private fun drawFallbackGradient(canvas: Canvas) {
            canvas.drawColor(Color.rgb(18, 22, 34))
        }

        private fun releaseAll() {
            mainHandler.removeCallbacks(drawRunnable)
            mediaPlayer?.let {
                runCatching {
                    it.stop()
                    it.release()
                }
            }
            mediaPlayer = null
            (animatedDrawable as? AnimatedImageDrawable)?.stop()
            animatedDrawable = null
            staticBitmap?.let {
                if (!it.isRecycled) it.recycle()
            }
            staticBitmap = null
            activeUriString = ""
            isVideoActive = false
        }
    }

    companion object {
        private const val TAG = "GridforkLiveWallpaper"
    }
}
