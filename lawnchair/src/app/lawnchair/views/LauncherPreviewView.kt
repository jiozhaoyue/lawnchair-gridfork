package app.lawnchair.views

import android.annotation.SuppressLint
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.annotation.UiThread
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.LauncherAppState
import com.android.launcher3.R
import com.android.launcher3.model.BgDataModel
import com.android.launcher3.preview.LauncherPreviewRenderer
import com.android.launcher3.util.ComponentKey
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.android.launcher3.util.RunnableList
import com.android.launcher3.util.Themes
import com.android.launcher3.widget.LauncherWidgetHolder
import com.google.android.material.progressindicator.CircularProgressIndicator
import kotlin.math.min

@SuppressLint("ViewConstructor")
class LauncherPreviewView(
    context: Context,
    private val idp: InvariantDeviceProfile,
    private val dummySmartspace: Boolean = false,
    private val dummyInsets: Boolean = false, // Note: New Renderer calculates insets internally based on Context
    private val appContext: Context = context.applicationContext,
) : FrameLayout(context) {

    private val onReadyCallbacks = RunnableList()
    private val onDestroyCallbacks = RunnableList()
    private var destroyed = false

    private var rendererView: View? = null
    private var rendererWidth: Int = 0
    private var rendererHeight: Int = 0

    private val spinner = CircularProgressIndicator(context).apply {
        val themedContext = ContextThemeWrapper(context, Themes.getActivityThemeRes(context))
        val textColor = Themes.getAttrColor(themedContext, R.attr.workspaceTextColor)
        isIndeterminate = true
        setIndicatorColor(textColor)
        trackCornerRadius = 1000
        alpha = 0f
        animate()
            .alpha(1f)
            .withLayer()
            .setStartDelay(100)
            .setDuration(300)
            .start()
    }

    init {
        clipChildren = true
        clipToPadding = true
        addView(spinner, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { gravity = Gravity.CENTER })
        loadAsync()
    }

    fun addOnReadyCallback(runnable: Runnable) {
        onReadyCallbacks.add(runnable)
    }

    @UiThread
    fun destroy() {
        destroyed = true
        onDestroyCallbacks.executeAllAndDestroy()
        removeAllViews()
        // Note: The new LauncherPreviewRenderer manages its own lifecycle observer via the Context.
        // If the Renderer exposes a close/destroy method in the future, call it here to prevent Model callback leaks.
    }

    private fun loadAsync() {
        // The new Renderer requires the LauncherModel to be passed in,
        // and it handles the loading callbacks internally.
        val model = LauncherAppState.getInstance(appContext).model

        // Create the renderer on the Main Thread (it initializes handlers)
        // Workspace.FIRST_SCREEN_ID is typically 0
        val workspaceScreenId = 0
        val themeRes = Themes.getActivityThemeRes(context)

        val renderer = LauncherPreviewRenderer(
            context,
            workspaceScreenId,
            null, // Wallpaper colors
            model,
            themeRes,
            idp,
        )

        if (dummySmartspace) {
            renderer.setWorkspaceSearchContainer(R.layout.smartspace_widget_placeholder)
        }

        // The renderer exposes a CompletableFuture that completes when the model is bound and view is measured
        renderer.initialRender.thenAcceptAsync({ view ->
            if (destroyed) return@thenAcceptAsync

            if (view != null) {
                configureAndAttachView(view)
            } else {
                onReadyCallbacks.executeAllAndDestroy()
                Log.e("LauncherPreviewView", "Model loading failed or View is null")
            }
        }, MAIN_EXECUTOR)
    }

    @UiThread
    private fun configureAndAttachView(view: View) {
        rendererWidth = view.measuredWidth.coerceAtLeast(1)
        rendererHeight = view.measuredHeight.coerceAtLeast(1)
        view.pivotX = 0f
        view.pivotY = 0f
        view.layoutParams = LayoutParams(rendererWidth, rendererHeight)
        removeView(spinner)
        rendererView = view
        addView(view)
        updateScale(view)
        requestLayout()
        onReadyCallbacks.executeAllAndDestroy()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child === rendererView && rendererWidth > 0 && rendererHeight > 0) {
                child.measure(
                    MeasureSpec.makeMeasureSpec(rendererWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(rendererHeight, MeasureSpec.EXACTLY),
                )
            } else {
                measureChildWithMargins(child, widthMeasureSpec, 0, heightMeasureSpec, 0)
            }
        }
        rendererView?.let { updateScale(it) }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val w = right - left
        val h = bottom - top
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child === rendererView && rendererWidth > 0 && rendererHeight > 0) {
                child.layout(0, 0, rendererWidth, rendererHeight)
                updateScale(child, w, h)
            } else {
                val cw = child.measuredWidth
                val ch = child.measuredHeight
                val cl = (w - cw) / 2
                val ct = (h - ch) / 2
                child.layout(cl, ct, cl + cw, ct + ch)
            }
        }
    }

    private fun updateScale(view: View, containerW: Int = measuredWidth, containerH: Int = measuredHeight) {
        if (rendererWidth <= 0 || rendererHeight <= 0 || containerW <= 0 || containerH <= 0) return

        val scale: Float = min(
            containerW.toFloat() / rendererWidth.toFloat(),
            containerH.toFloat() / rendererHeight.toFloat(),
        )
        view.pivotX = 0f
        view.pivotY = 0f
        view.scaleX = scale
        view.scaleY = scale
        view.translationX = (containerW - rendererWidth * scale) / 2f
        view.translationY = (containerH - rendererHeight * scale) / 2f
    }
}
