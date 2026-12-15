package com.paper.reader.reader.common

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Typeface
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.window.area.WindowAreaCapability
import androidx.window.area.WindowAreaController
import androidx.window.area.WindowAreaInfo
import androidx.window.area.WindowAreaPresentationSessionCallback
import androidx.window.area.WindowAreaSessionPresenter
import androidx.window.core.ExperimentalWindowApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** What the outer screen shows: the cover with the title beneath it. */
data class OuterCoverContent(
    val cover: Bitmap?,
    val title: String,
    val subtitle: String?,
    val background: Color,
    val ink: Color,
    val quiet: Color
)

enum class OuterScreenSupport { UNSUPPORTED, UNAVAILABLE, AVAILABLE }

@OptIn(ExperimentalWindowApi::class)
object OuterScreen {
    private const val TAG = "OuterScreen"

    /**
     * Whether this device can show content on its outer (rear-facing) screen: UNAVAILABLE while
     * folded or when the system won't allow it right now, UNSUPPORTED on phones without one.
     */
    fun support(): Flow<OuterScreenSupport> = runCatching {
        WindowAreaController.getOrCreate().windowAreaInfos.map { infos -> supportOf(rearArea(infos)) }
    }.getOrElse { flowOf(OuterScreenSupport.UNSUPPORTED) }
        .catch { emit(OuterScreenSupport.UNSUPPORTED) }

    internal fun rearArea(infos: List<WindowAreaInfo>): WindowAreaInfo? =
        infos.firstOrNull { it.type == WindowAreaInfo.Type.TYPE_REAR_FACING }

    private fun supportOf(info: WindowAreaInfo?): OuterScreenSupport {
        val status = info?.getCapability(WindowAreaCapability.Operation.OPERATION_PRESENT_ON_AREA)?.status
        return when (status) {
            null, WindowAreaCapability.Status.WINDOW_AREA_STATUS_UNSUPPORTED -> OuterScreenSupport.UNSUPPORTED
            WindowAreaCapability.Status.WINDOW_AREA_STATUS_AVAILABLE,
            WindowAreaCapability.Status.WINDOW_AREA_STATUS_ACTIVE -> OuterScreenSupport.AVAILABLE
            else -> OuterScreenSupport.UNAVAILABLE
        }
    }

    /**
     * Keeps a presentation on the outer screen while the activity is resumed and the device is
     * unfolded; it is re-opened after the device is folded and opened again, and closed on exit.
     */
    internal class Presenter(private val activity: Activity) {
        private val controller = runCatching { WindowAreaController.getOrCreate() }.getOrNull()
        private var session: WindowAreaSessionPresenter? = null
        private var requested = false
        private var failures = 0
        private var content: OuterCoverContent? = null
        private var keepAwake = false
        private var views: CoverViews? = null

        private val callback = object : WindowAreaPresentationSessionCallback {
            override fun onSessionStarted(session: WindowAreaSessionPresenter) {
                requested = false
                failures = 0
                this@Presenter.session = session
                val built = CoverViews(session.context)
                views = built
                session.setContentView(built.root)
                applyKeepAwake()
                content?.let(built::bind)
            }

            override fun onSessionEnded(t: Throwable?) {
                if (t != null) {
                    failures++
                    Log.w(TAG, "Outer screen session ended", t)
                }
                requested = false
                session = null
                views = null
            }

            override fun onContainerVisibilityChanged(isVisible: Boolean) = Unit
        }

        suspend fun run() {
            val controller = controller ?: return
            controller.windowAreaInfos.collect { infos ->
                val info = rearArea(infos) ?: return@collect
                val status = info.getCapability(WindowAreaCapability.Operation.OPERATION_PRESENT_ON_AREA).status
                // Give up after repeated refusals instead of flashing the outer screen on and off.
                if (status == WindowAreaCapability.Status.WINDOW_AREA_STATUS_AVAILABLE &&
                    session == null && !requested && failures < 3
                ) {
                    requested = true
                    runCatching {
                        controller.presentContentOnWindowArea(
                            info.token,
                            activity,
                            ContextCompat.getMainExecutor(activity),
                            callback
                        )
                    }.onFailure {
                        requested = false
                        failures++
                        Log.w(TAG, "Couldn't present on the outer screen", it)
                    }
                }
            }
        }

        fun update(next: OuterCoverContent, awake: Boolean) {
            content = next
            keepAwake = awake
            views?.bind(next)
            applyKeepAwake()
        }

        private fun applyKeepAwake() {
            val window = session?.window ?: return
            if (keepAwake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        fun close() {
            runCatching { session?.close() }
            session = null
            views = null
            requested = false
        }
    }

    /** Plain views: the presentation window has no Compose lifecycle owners. */
    private class CoverViews(context: android.content.Context) {
        private val density = context.resources.displayMetrics.density
        private val image = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
        }
        private val title = TextView(context).apply {
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            gravity = Gravity.CENTER
            maxLines = 3
        }
        private val subtitle = TextView(context).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER
            maxLines = 2
        }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            val pad = (28 * density).toInt()
            setPadding(pad, pad * 2, pad, pad * 2)
            addView(image, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(title, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (24 * density).toInt()
            })
            addView(subtitle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (6 * density).toInt()
            })
        }

        fun bind(content: OuterCoverContent) {
            root.setBackgroundColor(content.background.toArgb())
            image.setImageBitmap(content.cover)
            image.visibility = if (content.cover != null) View.VISIBLE else View.GONE
            title.text = content.title
            title.setTextColor(content.ink.toArgb())
            subtitle.text = content.subtitle.orEmpty()
            subtitle.setTextColor(content.quiet.toArgb())
            subtitle.visibility = if (content.subtitle.isNullOrBlank()) View.GONE else View.VISIBLE
        }
    }
}

/** Shows [content] on the outer screen while [enabled] and the reader is in the foreground. */
@Composable
fun OuterScreenCoverEffect(activity: Activity?, enabled: Boolean, content: OuterCoverContent, keepAwake: Boolean) {
    if (activity == null) return
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val resumed = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val presenter = remember(activity) { OuterScreen.Presenter(activity) }

    LaunchedEffect(presenter, content, keepAwake) { presenter.update(content, keepAwake) }
    // The system ends the session when the activity leaves the foreground; start it again on return.
    LaunchedEffect(presenter, enabled && resumed) {
        if (!(enabled && resumed)) {
            presenter.close()
            return@LaunchedEffect
        }
        try {
            presenter.run()
        } finally {
            presenter.close()
        }
    }
    DisposableEffect(presenter) { onDispose { presenter.close() } }
}

@Composable
fun rememberOuterScreenSupport(): State<OuterScreenSupport> =
    produceState(OuterScreenSupport.UNSUPPORTED) {
        OuterScreen.support().collect { value = it }
    }
