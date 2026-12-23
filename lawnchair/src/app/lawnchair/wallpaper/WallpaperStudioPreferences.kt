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

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.ui.preferences.LocalIsExpandedScreen
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceLayout
import com.android.launcher3.R
import com.android.launcher3.Utilities
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun WallpaperStudioPreferences(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    val dm = context.resources.displayMetrics
    val isLandscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

    val widthMultiplierAdapter = prefs2.wallpaperWidthMultiplier.getAdapter()
    val stepPerPageAdapter = prefs2.wallpaperStepPerPage.getAdapter()
    val minSpanAdapter = prefs2.wallpaperMinParallaxSpan.getAdapter()
    val initialXAdapter = prefs2.wallpaperInitialXOffset.getAdapter()
    val verticalYAdapter = prefs2.wallpaperVerticalOffset.getAdapter()
    val parallaxModeAdapter = prefs2.wallpaperParallaxMode.getAdapter()
    val reverseAdapter = prefs2.wallpaperReverseScroll.getAdapter()
    val liveForceAdapter = prefs2.wallpaperLiveForceScroll.getAdapter()
    val smoothAnimAdapter = prefs2.wallpaperSmoothAnimation.getAdapter()
    val dimAdapter = prefs2.wallpaperDimOpacity.getAdapter()
    val zoomAdapter = prefs2.wallpaperZoomAmount.getAdapter()
    val depthAdapter = prefs2.wallpaperDepthEffect.getAdapter()

    val portraitUriAdapter = prefs2.liveWallpaperPortraitUri.getAdapter()
    val landscapeUriAdapter = prefs2.liveWallpaperLandscapeUri.getAdapter()
    val scaleModeAdapter = prefs2.liveWallpaperScaleMode.getAdapter()
    val speedAdapter = prefs2.liveWallpaperPlaybackSpeed.getAdapter()
    val muteAdapter = prefs2.liveWallpaperMute.getAdapter()
    val liveDimAdapter = prefs2.liveWallpaperDim.getAdapter()
    val pauseHiddenAdapter = prefs2.liveWallpaperPauseOnHidden.getAdapter()

    val pickPortraitLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            portraitUriAdapter.onChange(uri.toString())
        }
    }

    val pickLandscapeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            landscapeUriAdapter.onChange(uri.toString())
        }
    }

    val computedPxWidth = min(16384, (dm.widthPixels * widthMultiplierAdapter.state.value).roundToInt())
    val maxSafeMultiplier = (16384f / dm.widthPixels.coerceAtLeast(1)).coerceIn(1f, 8f)

    PreferenceLayout(
        label = stringResource(id = R.string.wallpaper_studio_label),
        backArrowVisible = !LocalIsExpandedScreen.current,
        modifier = modifier,
    ) {
        PreferenceGroup(
            heading = stringResource(id = R.string.wallpaper_preview_label),
            description = stringResource(
                id = R.string.wallpaper_width_readout,
                widthMultiplierAdapter.state.value,
                computedPxWidth,
                dm.heightPixels,
                maxSafeMultiplier,
                if (isLandscape) "L" else "P",
            ),
        ) {
            WallpaperParallaxPreviewBar(
                widthMultiplier = widthMultiplierAdapter.state.value,
                minPages = minSpanAdapter.state.value,
                stepPerPage = stepPerPageAdapter.state.value,
                initialX = initialXAdapter.state.value,
                reverse = reverseAdapter.state.value,
                mode = parallaxModeAdapter.state.value,
            )
        }

        PreferenceGroup(heading = stringResource(id = R.string.wallpaper_parallax_group)) {
            SwitchPreference(
                adapter = prefs.wallpaperScrolling.getAdapter(),
                label = stringResource(id = R.string.wallpaper_scrolling_label),
            )
            ListPreference(
                adapter = parallaxModeAdapter,
                entries = listOf(
                    ListPreferenceEntry("STANDARD") { stringResource(id = R.string.wp_mode_standard) },
                    ListPreferenceEntry("FIXED_STEP") { stringResource(id = R.string.wp_mode_fixed_step) },
                    ListPreferenceEntry("EDGE_TO_EDGE") { stringResource(id = R.string.wp_mode_edge_to_edge) },
                    ListPreferenceEntry("CENTER_LOCKED") { stringResource(id = R.string.wp_mode_center_locked) },
                ),
                label = stringResource(id = R.string.wp_parallax_mode_label),
            )
            SliderPreference(
                label = stringResource(id = R.string.wp_width_multiplier_label),
                adapter = widthMultiplierAdapter,
                step = 0.25f,
                valueRange = 1.0f..8.0f,
                showAsPercentage = true,
            )
            SliderPreference(
                label = stringResource(id = R.string.wp_step_per_page_label),
                adapter = stepPerPageAdapter,
                step = 0.05f,
                valueRange = 0.0f..2.0f,
                showAsPercentage = true,
            )
            SliderPreference(
                label = stringResource(id = R.string.wp_min_parallax_span_label),
                adapter = minSpanAdapter,
                step = 1,
                valueRange = 2..20,
            )
            SliderPreference(
                label = stringResource(id = R.string.wp_initial_x_offset_label),
                adapter = initialXAdapter,
                step = 0.05f,
                valueRange = 0.0f..1.0f,
                showAsPercentage = true,
            )
            SliderPreference(
                label = stringResource(id = R.string.wp_vertical_offset_label),
                adapter = verticalYAdapter,
                step = 0.05f,
                valueRange = 0.0f..1.0f,
                showAsPercentage = true,
            )
            SwitchPreference(
                adapter = reverseAdapter,
                label = stringResource(id = R.string.wp_reverse_scroll_label),
            )
            SwitchPreference(
                adapter = liveForceAdapter,
                label = stringResource(id = R.string.wp_live_force_scroll_label),
            )
            SwitchPreference(
                adapter = smoothAnimAdapter,
                label = stringResource(id = R.string.wp_smooth_anim_label),
            )
        }

        PreferenceGroup(heading = stringResource(id = R.string.wp_effects_group)) {
            SliderPreference(
                label = stringResource(id = R.string.wp_dim_opacity_label),
                adapter = dimAdapter,
                step = 0.05f,
                valueRange = 0.0f..0.85f,
                showAsPercentage = true,
            )
            ExpandAndShrink(visible = Utilities.ATLEAST_R) {
                Column {
                    SwitchPreference(
                        adapter = depthAdapter,
                        label = stringResource(id = R.string.wallpaper_depth_effect_label),
                        description = stringResource(id = R.string.wallpaper_depth_effect_description),
                    )
                    SliderPreference(
                        label = stringResource(id = R.string.wp_zoom_amount_label),
                        adapter = zoomAdapter,
                        step = 0.01f,
                        valueRange = 0.0f..0.35f,
                        showAsPercentage = true,
                    )
                }
            }
            SwitchPreference(
                adapter = prefs2.showTopShadow.getAdapter(),
                label = stringResource(id = R.string.show_sys_ui_scrim),
            )
        }

        PreferenceGroup(
            heading = stringResource(id = R.string.gridfork_live_wallpaper_label),
            description = stringResource(id = R.string.gridfork_live_wallpaper_description),
        ) {
            ClickablePreference(
                label = stringResource(id = R.string.wp_pick_portrait_media),
                subtitle = portraitUriAdapter.state.value.ifBlank { stringResource(id = R.string.wp_not_selected) },
                onClick = { pickPortraitLauncher.launch(arrayOf("image/*", "video/*")) },
            )
            ClickablePreference(
                label = stringResource(id = R.string.wp_pick_landscape_media),
                subtitle = landscapeUriAdapter.state.value.ifBlank { stringResource(id = R.string.wp_not_selected) },
                onClick = { pickLandscapeLauncher.launch(arrayOf("image/*", "video/*")) },
            )
            if (portraitUriAdapter.state.value.isNotBlank() || landscapeUriAdapter.state.value.isNotBlank()) {
                ClickablePreference(
                    label = stringResource(id = R.string.wp_clear_media),
                    onClick = {
                        portraitUriAdapter.onChange("")
                        landscapeUriAdapter.onChange("")
                    },
                )
            }
            ListPreference(
                adapter = scaleModeAdapter,
                entries = listOf(
                    ListPreferenceEntry("PANORAMA") { stringResource(id = R.string.wp_scale_panorama) },
                    ListPreferenceEntry("CROP") { stringResource(id = R.string.wp_scale_crop) },
                    ListPreferenceEntry("FIT") { stringResource(id = R.string.wp_scale_fit) },
                    ListPreferenceEntry("STRETCH") { stringResource(id = R.string.wp_scale_stretch) },
                ),
                label = stringResource(id = R.string.wp_scale_mode_label),
            )
            SliderPreference(
                label = stringResource(id = R.string.wp_playback_speed_label),
                adapter = speedAdapter,
                step = 0.05f,
                valueRange = 0.25f..2.0f,
                showAsPercentage = true,
            )
            SliderPreference(
                label = stringResource(id = R.string.wp_live_dim_label),
                adapter = liveDimAdapter,
                step = 0.05f,
                valueRange = 0.0f..0.85f,
                showAsPercentage = true,
            )
            SwitchPreference(
                adapter = muteAdapter,
                label = stringResource(id = R.string.wp_live_mute_label),
            )
            SwitchPreference(
                adapter = pauseHiddenAdapter,
                label = stringResource(id = R.string.wp_live_pause_hidden_label),
            )
            ClickablePreference(
                label = stringResource(id = R.string.wp_apply_live_engine),
                onClick = {
                    val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                        putExtra(
                            WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                            ComponentName(context, GridforkLiveWallpaperService::class.java),
                        )
                    }
                    runCatching { context.startActivity(intent) }
                        .onFailure {
                            Toast.makeText(
                                context,
                                it.message ?: "Unable to open live wallpaper chooser",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                },
            )
            ClickablePreference(
                label = stringResource(id = R.string.wp_open_system_picker),
                onClick = {
                    val intent = Intent(Intent.ACTION_SET_WALLPAPER)
                    runCatching { context.startActivity(Intent.createChooser(intent, null)) }
                },
            )
        }
    }
}

@Composable
private fun WallpaperParallaxPreviewBar(
    widthMultiplier: Float,
    minPages: Int,
    stepPerPage: Float,
    initialX: Float,
    reverse: Boolean,
    mode: String,
) {
    val bgColor = MaterialTheme.colorScheme.surfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
        ) {
            val w = size.width
            val h = size.height
            drawRoundRect(
                color = bgColor,
                cornerRadius = CornerRadius(12f, 12f),
            )
            val safeMult = widthMultiplier.coerceAtLeast(1f)
            val viewportW = (w / safeMult).coerceIn(12f, w)
            val travelMax = (w - viewportW).coerceAtLeast(0f)
            val pageCount = minPages.coerceIn(2, 20)
            for (i in 0 until pageCount) {
                val progress = if (pageCount <= 1) 0f else i.toFloat() / (pageCount - 1)
                var offset = if (mode == "CENTER_LOCKED") {
                    0.5f
                } else {
                    (initialX + progress * stepPerPage).coerceIn(0f, 1f)
                }
                if (reverse) offset = 1f - offset
                val left = offset * travelMax
                val isEdge = i == 0 || i == pageCount - 1
                drawRoundRect(
                    color = if (isEdge) primaryColor.copy(alpha = 0.25f) else secondaryColor.copy(alpha = 0.14f),
                    topLeft = Offset(left, 6f),
                    size = Size(viewportW, h - 12f),
                    cornerRadius = CornerRadius(8f, 8f),
                )
                drawRoundRect(
                    color = if (isEdge) primaryColor else secondaryColor.copy(alpha = 0.6f),
                    topLeft = Offset(left, 6f),
                    size = Size(viewportW, h - 12f),
                    cornerRadius = CornerRadius(8f, 8f),
                    style = Stroke(width = if (isEdge) 3f else 1.5f),
                )
            }
        }
        Text(
            text = stringResource(id = R.string.wp_preview_caption, minPages, mode),
            style = MaterialTheme.typography.bodySmall,
            color = labelColor,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}
