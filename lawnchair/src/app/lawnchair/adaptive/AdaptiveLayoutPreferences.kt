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

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.lawnchair.DeviceProfileOverrides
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
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AdaptiveLayoutPreferences(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()

    val policyAdapter = prefs2.orientationPolicy.getAdapter()
    val modeAdapter = prefs2.adaptiveLayoutMode.getAdapter()
    val transitionStyleAdapter = prefs2.orientationTransitionStyle.getAdapter()
    val transitionDurationAdapter = prefs2.orientationTransitionDurationMs.getAdapter()
    val landColsAdapter = prefs2.landscapeWorkspaceColumns.getAdapter()
    val landRowsAdapter = prefs2.landscapeWorkspaceRows.getAdapter()
    val landHotseatAdapter = prefs2.landscapeHotseatColumns.getAdapter()
    val landIconSizeAdapter = prefs2.landscapeIconSizeFactor.getAdapter()
    val landLabelSizeAdapter = prefs2.landscapeLabelSizeFactor.getAdapter()

    val maxGrid = if (prefs.workspaceIncreaseMaxGridSize.get()) 20 else 12

    PreferenceLayout(
        label = stringResource(id = R.string.adaptive_layout_label),
        backArrowVisible = !LocalIsExpandedScreen.current,
        modifier = modifier,
    ) {
        PreferenceGroup(
            heading = stringResource(id = R.string.orientation_policy_group),
            description = stringResource(id = R.string.adaptive_layout_description),
        ) {
            ListPreference(
                adapter = policyAdapter,
                entries = listOf(
                    ListPreferenceEntry("AUTO_ROTATE") { stringResource(id = R.string.orient_auto_rotate) },
                    ListPreferenceEntry("SYSTEM") { stringResource(id = R.string.orient_follow_system) },
                    ListPreferenceEntry("PORTRAIT") { stringResource(id = R.string.orient_portrait_only) },
                    ListPreferenceEntry("LANDSCAPE") { stringResource(id = R.string.orient_landscape_only) },
                ),
                label = stringResource(id = R.string.orientation_policy_label),
            )
            ListPreference(
                adapter = modeAdapter,
                entries = listOf(
                    ListPreferenceEntry(DeviceProfileOverrides.MODE_AUTO_TRANSPOSE) {
                        stringResource(id = R.string.adaptive_mode_auto_transpose)
                    },
                    ListPreferenceEntry(DeviceProfileOverrides.MODE_DUAL_PROFILE) {
                        stringResource(id = R.string.adaptive_mode_dual_profile)
                    },
                    ListPreferenceEntry(DeviceProfileOverrides.MODE_SAME) {
                        stringResource(id = R.string.adaptive_mode_same)
                    },
                ),
                label = stringResource(id = R.string.adaptive_mode_label),
            )
        }

        PreferenceGroup(heading = stringResource(id = R.string.orient_transition_group)) {
            SwitchPreference(
                adapter = prefs2.preserveLargeFolderSpanOnGridChange.getAdapter(),
                label = stringResource(id = R.string.preserve_large_folder_span_label),
                description = stringResource(id = R.string.preserve_large_folder_span_description),
            )
            ListPreference(
                adapter = transitionStyleAdapter,
                entries = listOf(
                    ListPreferenceEntry("FADE_SCALE") { stringResource(id = R.string.orient_anim_fade_scale) },
                    ListPreferenceEntry("FADE") { stringResource(id = R.string.orient_anim_fade) },
                    ListPreferenceEntry("SLIDE") { stringResource(id = R.string.orient_anim_slide) },
                    ListPreferenceEntry("NONE") { stringResource(id = R.string.orient_anim_none) },
                ),
                label = stringResource(id = R.string.orient_anim_style_label),
            )
            ExpandAndShrink(visible = transitionStyleAdapter.state.value != "NONE") {
                SliderPreference(
                    label = stringResource(id = R.string.orient_anim_duration_label),
                    adapter = transitionDurationAdapter,
                    step = 20,
                    valueRange = 120..600,
                    showUnit = "ms",
                )
            }
        }

        PreferenceGroup(heading = stringResource(id = R.string.landscape_profile_group)) {
            SliderPreference(
                label = stringResource(id = R.string.landscape_columns_label),
                adapter = landColsAdapter,
                step = 1,
                valueRange = 3..maxGrid,
            )
            SliderPreference(
                label = stringResource(id = R.string.landscape_rows_label),
                adapter = landRowsAdapter,
                step = 1,
                valueRange = 3..maxGrid,
            )
            SliderPreference(
                label = stringResource(id = R.string.landscape_hotseat_label),
                adapter = landHotseatAdapter,
                step = 1,
                valueRange = 3..maxGrid,
            )
            SliderPreference(
                label = stringResource(id = R.string.landscape_icon_size_label),
                adapter = landIconSizeAdapter,
                step = 0.05f,
                valueRange = 0.5f..1.5f,
                showAsPercentage = true,
            )
            SliderPreference(
                label = stringResource(id = R.string.landscape_label_size_label),
                adapter = landLabelSizeAdapter,
                step = 0.05f,
                valueRange = 0.5f..1.5f,
                showAsPercentage = true,
            )
        }

        PreferenceGroup(heading = stringResource(id = R.string.dual_profile_sync_group)) {
            ClickablePreference(
                label = stringResource(id = R.string.sync_portrait_to_landscape),
                subtitle = stringResource(
                    id = R.string.sync_db_subtitle,
                    prefs.workspaceRows.get(),
                    prefs.workspaceColumns.get(),
                    landRowsAdapter.state.value,
                    landColsAdapter.state.value,
                ),
                onClick = {
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            OrientationProfileHelper.transposeDatabase(
                                context = context,
                                srcRows = prefs.workspaceRows.get(),
                                srcCols = prefs.workspaceColumns.get(),
                                srcHotseat = prefs.hotseatColumns.get(),
                                dstRows = landRowsAdapter.state.value,
                                dstCols = landColsAdapter.state.value,
                                dstHotseat = landHotseatAdapter.state.value,
                            )
                        }
                        if (res.ok) {
                            InvariantDeviceProfile.INSTANCE.get(context).onPreferencesChanged(context)
                            Toast.makeText(
                                context,
                                context.getString(
                                    R.string.sync_transpose_ok,
                                    res.targetDbName,
                                    res.placedCount,
                                    res.screensUsed,
                                ),
                                Toast.LENGTH_LONG,
                            ).show()
                        } else {
                            Toast.makeText(
                                context,
                                res.error ?: "Transpose failed",
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                },
            )
            ClickablePreference(
                label = stringResource(id = R.string.sync_landscape_to_portrait),
                subtitle = stringResource(
                    id = R.string.sync_db_subtitle,
                    landRowsAdapter.state.value,
                    landColsAdapter.state.value,
                    prefs.workspaceRows.get(),
                    prefs.workspaceColumns.get(),
                ),
                onClick = {
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            OrientationProfileHelper.transposeDatabase(
                                context = context,
                                srcRows = landRowsAdapter.state.value,
                                srcCols = landColsAdapter.state.value,
                                srcHotseat = landHotseatAdapter.state.value,
                                dstRows = prefs.workspaceRows.get(),
                                dstCols = prefs.workspaceColumns.get(),
                                dstHotseat = prefs.hotseatColumns.get(),
                            )
                        }
                        if (res.ok) {
                            InvariantDeviceProfile.INSTANCE.get(context).onPreferencesChanged(context)
                            Toast.makeText(
                                context,
                                context.getString(
                                    R.string.sync_transpose_ok,
                                    res.targetDbName,
                                    res.placedCount,
                                    res.screensUsed,
                                ),
                                Toast.LENGTH_LONG,
                            ).show()
                        } else {
                            Toast.makeText(
                                context,
                                res.error ?: "Transpose failed",
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                },
            )
        }
    }
}
