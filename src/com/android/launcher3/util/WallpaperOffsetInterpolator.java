package com.android.launcher3.util;

import static android.content.Intent.ACTION_WALLPAPER_CHANGED;

import static com.android.launcher3.util.Executors.UI_HELPER_EXECUTOR;

import android.app.WallpaperManager;
import android.content.Context;
import android.os.Handler;
import android.os.IBinder;
import android.os.Message;
import android.os.SystemClock;
import android.util.Log;
import android.view.animation.Interpolator;

import app.lawnchair.preferences.PreferenceManager;
import app.lawnchair.preferences2.PreferenceCacheExtensionsKt;
import app.lawnchair.preferences2.PreferenceManager2;
import androidx.annotation.AnyThread;

import com.android.app.animation.Interpolators;
import com.android.launcher3.Utilities;
import com.android.launcher3.Workspace;

/**
 * Utility class to handle wallpaper scrolling along with workspace.
 */
public class WallpaperOffsetInterpolator {

    private static final int[] sTempInt = new int[2];
    private static final String TAG = "WPOffsetInterpolator";
    private static final int ANIMATION_DURATION = 250;

    // Don't use all the wallpaper for parallax until you have at least this many pages
    private static final int MIN_PARALLAX_PAGE_SPAN = 4;

    private final SimpleBroadcastReceiver mWallpaperChangeReceiver;
    private final Workspace<?> mWorkspace;
    private final boolean mIsRtl;
    private final Handler mHandler;

    private boolean mRegistered = false;
    private IBinder mWindowToken;
    private boolean mWallpaperIsLiveWallpaper;

    private boolean mLockedToDefaultPage;
    private int mNumScreens;

    private PreferenceManager prefs;
    private PreferenceManager2 prefs2;

    public WallpaperOffsetInterpolator(Workspace<?> workspace) {
        mWorkspace = workspace;
        mWallpaperChangeReceiver = new SimpleBroadcastReceiver(
                workspace.getContext(), UI_HELPER_EXECUTOR, i -> onWallpaperChanged());
        mIsRtl = Utilities.isRtl(workspace.getResources());
        mHandler = new OffsetHandler(workspace.getContext());
        prefs = PreferenceManager.getInstance(workspace.getContext());
        prefs2 = PreferenceManager2.getInstance(workspace.getContext());
    }

    private int getMinParallaxPageSpan() {
        return Math.max(2, Math.min(20,
                PreferenceCacheExtensionsKt.firstCached(prefs2.getWallpaperMinParallaxSpan())));
    }

    private float getStepPerPage() {
        return Math.max(0f, Math.min(2f,
                PreferenceCacheExtensionsKt.firstCached(prefs2.getWallpaperStepPerPage())));
    }

    private float getInitialXOffset() {
        return Utilities.boundToRange(
                PreferenceCacheExtensionsKt.firstCached(prefs2.getWallpaperInitialXOffset()),
                0f, 1f);
    }

    private float getVerticalOffset() {
        return Utilities.boundToRange(
                PreferenceCacheExtensionsKt.firstCached(prefs2.getWallpaperVerticalOffset()),
                0f, 1f);
    }

    private boolean isReverseScroll() {
        return PreferenceCacheExtensionsKt.firstCached(prefs2.getWallpaperReverseScroll());
    }

    private boolean isLiveForceScroll() {
        return PreferenceCacheExtensionsKt.firstCached(prefs2.getWallpaperLiveForceScroll());
    }

    private boolean isSmoothAnimationEnabled() {
        return PreferenceCacheExtensionsKt.firstCached(prefs2.getWallpaperSmoothAnimation());
    }

    private String getParallaxMode() {
        return PreferenceCacheExtensionsKt.firstCached(prefs2.getWallpaperParallaxMode());
    }

    /**
     * Locks the wallpaper offset to the offset in the default state of Launcher.
     */
    public void setLockToDefaultPage(boolean lockToDefaultPage) {
        mLockedToDefaultPage = lockToDefaultPage;
    }

    public boolean isLockedToDefaultPage() {
        return mLockedToDefaultPage;
    }

    /**
     * Computes the wallpaper offset as an int ratio (out[0] / out[1])
     *
     * TODO: do different behavior if it's  a live wallpaper?
     */
    private void wallpaperOffsetForScroll(int scroll, int numScrollableScreens, final int[] out) {
        final int precision = 10000;
        out[1] = precision;

        String mode = getParallaxMode();
        float anchorX = getInitialXOffset();
        if (!prefs.getWallpaperScrolling().get() || mLockedToDefaultPage
                || numScrollableScreens <= 1 || "CENTER_LOCKED".equals(mode)) {
            float fixed = "CENTER_LOCKED".equals(mode) ? 0.5f : (mIsRtl ? 1f - anchorX : anchorX);
            out[0] = Math.round(Utilities.boundToRange(fixed, 0f, 1f) * precision);
            return;
        }

        int minSpan = getMinParallaxPageSpan();
        int numScreensForWallpaperParallax;
        if ("EDGE_TO_EDGE".equals(mode) || (mWallpaperIsLiveWallpaper && !isLiveForceScroll())) {
            numScreensForWallpaperParallax = numScrollableScreens;
        } else {
            numScreensForWallpaperParallax = Math.max(minSpan, numScrollableScreens);
        }

        int endIndex = getNumPagesExcludingEmpty() - 1;
        final int leftPageIndex = mIsRtl ? endIndex : 0;
        final int rightPageIndex = mIsRtl ? 0 : endIndex;

        int leftPageScrollX = mWorkspace.getScrollForPage(leftPageIndex);
        int rightPageScrollX = mWorkspace.getScrollForPage(rightPageIndex);
        int scrollRange = rightPageScrollX - leftPageScrollX;
        if (scrollRange <= 0) {
            out[0] = Math.round(anchorX * precision);
            return;
        }

        int adjustedScroll = scroll - leftPageScrollX -
                mWorkspace.getLayoutTransitionOffsetForPage(0);
        adjustedScroll = Utilities.boundToRange(adjustedScroll, 0, scrollRange);
        float progress = (float) adjustedScroll / (float) scrollRange; // 0..1 across active pages
        float stepFactor = getStepPerPage();
        float offset;
        if ("FIXED_STEP".equals(mode)) {
            // Fixed travel per page relative to minSpan (e.g. step=1.0 -> 1/(minSpan-1) per page).
            float perPage = stepFactor / Math.max(1f, minSpan - 1f);
            float travel = perPage * (numScrollableScreens - 1);
            offset = anchorX + progress * travel;
        } else {
            float travel = (float) (numScrollableScreens - 1)
                    / Math.max(1f, numScreensForWallpaperParallax - 1f);
            travel *= stepFactor;
            offset = anchorX + progress * travel;
        }
        if (mIsRtl) {
            offset = 1f - offset;
        }
        if (isReverseScroll()) {
            offset = 1f - offset;
        }
        offset = Utilities.boundToRange(offset, 0f, 1f);
        out[0] = Math.round(offset * precision);
    }

    public float wallpaperOffsetForScroll(int scroll) {
        wallpaperOffsetForScroll(scroll, getNumScrollableScreensExcludingEmpty(), sTempInt);
        return ((float) sTempInt[0]) / sTempInt[1];
    }

    /**
     * Returns the number of screens that can be scrolled.
     *
     * <p>In an usual phone UI, the number of scrollable screens is equal to the number of
     * CellLayouts because each screen has exactly 1 CellLayout.
     *
     * <p>In a n-panels UI, a screen shows n panels. Each panel has at most 1 CellLayout. Take
     * 2-panels UI as an example: let's say there are 5 CellLayouts in the Workspace. the number of
     * scrollable screens will be 3 = ⌈5 / 2⌉.
     */
    private int getNumScrollableScreensExcludingEmpty() {
        float numOfPages = getNumPagesExcludingEmpty();
        return (int) Math.ceil(numOfPages / mWorkspace.getPanelCount());
    }

    /**
     * Returns the number of non-empty pages in the Workspace.
     *
     * <p>If a user starts dragging on the rightmost (or leftmost in RTL), an empty CellLayout is
     * added to the Workspace. This empty CellLayout add as a hover-over target for adding a new
     * page. To avoid janky motion effect, we ignore this empty CellLayout.
     */
    private int getNumPagesExcludingEmpty() {
        int numOfPages = mWorkspace.getChildCount();
        if (numOfPages >= getMinParallaxPageSpan() && mWorkspace.hasExtraEmptyScreens()) {
            return numOfPages - mWorkspace.getPanelCount();
        } else {
            return numOfPages;
        }
    }

    public void syncWithScroll() {
        int numScreens = getNumScrollableScreensExcludingEmpty();
        // LC-Note: Use wrap-aware scroll to preserve wallpaper parallax during infinite scrolling.
        wallpaperOffsetForScroll(mWorkspace.getScrollForWallpaper(), numScreens, sTempInt);
        Message msg = Message.obtain(mHandler, MSG_UPDATE_OFFSET, sTempInt[0], sTempInt[1],
                mWindowToken);
        if (numScreens != mNumScreens) {
            if (mNumScreens > 0 && isSmoothAnimationEnabled()) {
                // Don't animate if we're going from 0 screens or animation disabled
                msg.what = MSG_START_ANIMATION;
            }
            mNumScreens = numScreens;
            updateOffset();
        }
        if (mHandler instanceof OffsetHandler oh) {
            oh.setVerticalOffset(getVerticalOffset());
        }
        msg.sendToTarget();
    }

    /** Returns the number of pages used for the wallpaper parallax. */
    public int getNumPagesForWallpaperParallax() {
        String mode = getParallaxMode();
        if ("EDGE_TO_EDGE".equals(mode) || (mWallpaperIsLiveWallpaper && !isLiveForceScroll())) {
            return Math.max(1, mNumScreens);
        } else {
            return Math.max(getMinParallaxPageSpan(), mNumScreens);
        }
    }

    @AnyThread
    private void updateOffset() {
        Message.obtain(mHandler, MSG_SET_NUM_PARALLAX, getNumPagesForWallpaperParallax(), 0,
                mWindowToken).sendToTarget();
    }

    public void jumpToFinal() {
        Message.obtain(mHandler, MSG_JUMP_TO_FINAL, mWindowToken).sendToTarget();
    }

    public void setWindowToken(IBinder token) {
        mWindowToken = token;
        if (mWindowToken == null && mRegistered) {
            mWallpaperChangeReceiver.unregisterReceiverSafely();
            mRegistered = false;
        } else if (mWindowToken != null && !mRegistered) {
            mWallpaperChangeReceiver.register(ACTION_WALLPAPER_CHANGED);
            onWallpaperChanged();
            mRegistered = true;
        }
    }

    private void onWallpaperChanged() {
        UI_HELPER_EXECUTOR.execute(() -> {
            // Updating the boolean on a background thread is fine as the assignments are atomic
            mWallpaperIsLiveWallpaper = WallpaperManager.getInstance(mWorkspace.getContext())
                    .getWallpaperInfo() != null;
            updateOffset();
        });
    }

    private static final int MSG_START_ANIMATION = 1;
    private static final int MSG_UPDATE_OFFSET = 2;
    private static final int MSG_APPLY_OFFSET = 3;
    private static final int MSG_SET_NUM_PARALLAX = 4;
    private static final int MSG_JUMP_TO_FINAL = 5;

    private static class OffsetHandler extends Handler {

        private final Interpolator mInterpolator;
        private final WallpaperManager mWM;

        private float mCurrentOffset = 0.5f; // to force an initial update
        private boolean mAnimating;
        private long mAnimationStartTime;
        private float mAnimationStartOffset;

        private float mFinalOffset;
        private float mOffsetX;
        private volatile float mOffsetY = 0.5f;

        void setVerticalOffset(float offsetY) {
            mOffsetY = Utilities.boundToRange(offsetY, 0f, 1f);
        }

        public OffsetHandler(Context context) {
            super(UI_HELPER_EXECUTOR.getLooper());
            mInterpolator = Interpolators.DECELERATE_1_5;
            mWM = WallpaperManager.getInstance(context);
        }

        @Override
        public void handleMessage(Message msg) {
            final IBinder token = (IBinder) msg.obj;
            if (token == null) {
                return;
            }

            switch (msg.what) {
                case MSG_START_ANIMATION: {
                    mAnimating = true;
                    mAnimationStartOffset = mCurrentOffset;
                    mAnimationStartTime = msg.getWhen();
                    // Follow through
                }
                case MSG_UPDATE_OFFSET:
                    mFinalOffset = ((float) msg.arg1) / msg.arg2;
                    // Follow through
                case MSG_APPLY_OFFSET: {
                    float oldOffset = mCurrentOffset;
                    if (mAnimating) {
                        long durationSinceAnimation = SystemClock.uptimeMillis()
                                - mAnimationStartTime;
                        float t0 = durationSinceAnimation / (float) ANIMATION_DURATION;
                        float t1 = mInterpolator.getInterpolation(t0);
                        mCurrentOffset = mAnimationStartOffset +
                                (mFinalOffset - mAnimationStartOffset) * t1;
                        mAnimating = durationSinceAnimation < ANIMATION_DURATION;
                    } else {
                        mCurrentOffset = mFinalOffset;
                    }

                    if (Float.compare(mCurrentOffset, oldOffset) != 0) {
                        setOffsetSafely(token);
                        // Force the wallpaper offset steps to be set again, because another app
                        // might have changed them
                        mWM.setWallpaperOffsetSteps(mOffsetX, 1.0f);
                    }
                    if (mAnimating) {
                        // If we are animating, keep updating the offset
                        Message.obtain(this, MSG_APPLY_OFFSET, token).sendToTarget();
                    }
                    return;
                }
                case MSG_SET_NUM_PARALLAX: {
                    // Set wallpaper offset steps (1 / (number of screens - 1))
                    int denom = Math.max(1, msg.arg1 - 1);
                    mOffsetX = 1.0f / denom;
                    mWM.setWallpaperOffsetSteps(mOffsetX, 1.0f);
                    return;
                }
                case MSG_JUMP_TO_FINAL: {
                    if (Float.compare(mCurrentOffset, mFinalOffset) != 0) {
                        mCurrentOffset = mFinalOffset;
                        setOffsetSafely(token);
                    }
                    mAnimating = false;
                    return;
                }
            }
        }

        private void setOffsetSafely(IBinder token) {
            try {
                mWM.setWallpaperOffsets(token, mCurrentOffset, mOffsetY);
            } catch (IllegalArgumentException e) {
                Log.e(TAG, "Error updating wallpaper offset: " + e);
            } catch (SecurityException e) {
                // Some OEM builds (e.g. Huawei EMUI) fetch the wallpaper bitmap inside
                // setWallpaperOffsets(), which requires READ_EXTERNAL_STORAGE on API <= 28.
                Log.e(TAG, "Error updating wallpaper offset: " + e);
            }
        }
    }
}
