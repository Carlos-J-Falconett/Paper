package com.paper.reader.feature.shelf

import android.graphics.Bitmap
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Filament
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.PixelBufferDescriptor
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.Texture
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.UiHelper
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.Gltfio
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 3D shelf objects (GLB files), drawn with Filament. The shelf never draws a model: it shows the
 * snapshot [ModelSnapshot] takes once, when the file is picked. Only [DividerModelView] (the
 * inspector, after a long press) runs the 3D engine, and only while it is open.
 */
private const val TAG = "Paper3D"

private object Filament3D {
    @Volatile private var ready = false

    fun init() {
        if (ready) return
        synchronized(this) {
            if (!ready) {
                Filament.init()
                Gltfio.init()
                ready = true
            }
        }
    }
}

/**
 * Everything one model needs on one [Engine]: its scene, a soft studio light, and the model.
 * Every call must come from the thread the engine was made on.
 */
private class ModelStage(bytes: ByteBuffer) {
    val engine: Engine = Engine.create()
    val renderer: Renderer = engine.createRenderer()
    val scene: Scene = engine.createScene()
    val view: View = engine.createView()
    private val cameraEntity = EntityManager.get().create()
    val camera: Camera = engine.createCamera(cameraEntity)
    private val sun = EntityManager.get().create()
    private val indirect: IndirectLight
    private val materials = UbershaderProvider(engine)
    private val assetLoader = AssetLoader(engine, materials, EntityManager.get())
    private val resourceLoader = ResourceLoader(engine)
    val asset: FilamentAsset

    /** Model center and the radius of a ball around it, in model units. */
    val center: FloatArray
    val halfExtent: FloatArray
    val radius: Float

    init {
        view.scene = scene
        view.camera = camera
        view.blendMode = View.BlendMode.TRANSLUCENT
        renderer.clearOptions = renderer.clearOptions.apply {
            clear = true
            clearColor = doubleArrayOf(0.0, 0.0, 0.0, 0.0)
        }
        // Even light from all around (no environment map to ship), plus a key light from the
        // upper left so the shape reads.
        indirect = IndirectLight.Builder()
            .irradiance(1, floatArrayOf(1f, 1f, 1f))
            .intensity(32_000f)
            .build(engine)
        scene.indirectLight = indirect
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(1f, 0.98f, 0.95f)
            .intensity(90_000f)
            .direction(0.45f, -0.6f, -0.65f)
            .castShadows(false)
            .build(engine, sun)
        scene.addEntity(sun)

        asset = assetLoader.createAsset(bytes) ?: run {
            destroyEngineParts()
            error("not a model this viewer can read")
        }
        resourceLoader.loadResources(asset)
        asset.releaseSourceData()
        scene.addEntities(asset.entities)

        val box = asset.boundingBox
        center = box.center
        halfExtent = box.halfExtent.map { max(it, 1e-4f) }.toFloatArray()
        radius = sqrt(halfExtent.sumOf { (it * it).toDouble() }).toFloat()
    }

    /** Turns the model [yaw]° around its upright axis and [pitch]° towards the viewer, about its center. */
    fun pose(yaw: Float, pitch: Float, scale: Float = 1f) {
        val m = FloatArray(16)
        android.opengl.Matrix.setIdentityM(m, 0)
        android.opengl.Matrix.rotateM(m, 0, pitch, 1f, 0f, 0f)
        android.opengl.Matrix.rotateM(m, 0, yaw, 0f, 1f, 0f)
        android.opengl.Matrix.scaleM(m, 0, scale, scale, scale)
        android.opengl.Matrix.translateM(m, 0, -center[0], -center[1], -center[2])
        val tm = engine.transformManager
        tm.setTransform(tm.getInstance(asset.root), m)
    }

    fun destroy() {
        scene.removeEntities(asset.entities)
        assetLoader.destroyAsset(asset)
        destroyEngineParts()
    }

    private fun destroyEngineParts() {
        resourceLoader.destroy()
        assetLoader.destroy()
        materials.destroyMaterials()
        materials.destroy()
        engine.destroyEntity(sun)
        EntityManager.get().destroy(sun)
        engine.destroyIndirectLight(indirect)
        engine.destroyRenderer(renderer)
        engine.destroyView(view)
        engine.destroyScene(scene)
        engine.destroyCameraComponent(cameraEntity)
        EntityManager.get().destroy(cameraEntity)
        engine.destroy()
    }
}

private fun readModel(file: File): ByteBuffer {
    val bytes = file.readBytes()
    return ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).also { it.flip() }
}

/** The angle the shelf snapshot is taken from: turned a little, so it doesn't look flat. */
private const val SNAPSHOT_YAW = 20f
private const val SNAPSHOT_PITCH = 8f

/** Snapshot size: tall enough for the biggest divider on a dense screen. */
private const val SNAPSHOT_HEIGHT_PX = 480
private const val SNAPSHOT_MAX_WIDTH_PX = 1440

object ModelSnapshot {
    /** Filament wants one thread per engine; snapshots get their own. */
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "paper-3d-snapshot") }

    class Result(val bitmap: Bitmap, val aspect: Float)

    /**
     * Draws the GLB [file] once, off screen and tightly framed on a transparent background, for
     * the shelf. Null if the file can't be drawn.
     */
    suspend fun take(file: File): Result? = withContext(Dispatchers.IO) {
        val bytes = runCatching { readModel(file) }.getOrNull() ?: return@withContext null
        runCatching { thread.submit<Result?> { render(bytes) }.get(30, TimeUnit.SECONDS) }
            .onFailure { Log.w(TAG, "snapshot failed", it) }
            .getOrNull()
    }

    private fun render(bytes: ByteBuffer): Result? {
        Filament3D.init()
        val stage = runCatching { ModelStage(bytes) }.onFailure { Log.w(TAG, "model load failed", it) }.getOrNull() ?: return null
        var swapChain: SwapChain? = null
        try {
            stage.pose(SNAPSHOT_YAW, SNAPSHOT_PITCH)
            // Frame exactly what the camera sees: the turned box's extent across and up.
            val (hw, hh) = turnedExtent(stage.halfExtent, SNAPSHOT_YAW, SNAPSHOT_PITCH)
            val aspect = (hw / hh).coerceIn(0.05f, 6f)
            var heightPx = SNAPSHOT_HEIGHT_PX
            var widthPx = (heightPx * aspect).roundToInt()
            if (widthPx > SNAPSHOT_MAX_WIDTH_PX) {
                widthPx = SNAPSHOT_MAX_WIDTH_PX
                heightPx = (widthPx / aspect).roundToInt().coerceAtLeast(16)
            }
            widthPx = widthPx.coerceAtLeast(8)

            val r = stage.radius.toDouble()
            val margin = 1.02
            stage.camera.setProjection(
                Camera.Projection.ORTHO,
                -hw * margin, hw * margin, -hh * margin, hh * margin, 0.01 * r, 6 * r
            )
            stage.camera.lookAt(0.0, 0.0, 3 * r, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0)
            stage.view.viewport = Viewport(0, 0, widthPx, heightPx)

            swapChain = stage.engine.createSwapChain(widthPx, heightPx, SwapChain.CONFIG_TRANSPARENT or SwapChain.CONFIG_READABLE)
            val pixels = ByteBuffer.allocateDirect(widthPx * heightPx * 4)
            val done = CountDownLatch(1)
            // A couple of frames first so every material is ready, then read the last one.
            repeat(3) { frame ->
                var began = false
                for (attempt in 0 until 20) {
                    if (stage.renderer.beginFrame(swapChain, System.nanoTime())) { began = true; break }
                    Thread.sleep(16)
                }
                if (!began) { Log.w(TAG, "snapshot: no frame"); return null }
                stage.renderer.render(stage.view)
                if (frame == 2) {
                    stage.renderer.readPixels(
                        0, 0, widthPx, heightPx,
                        PixelBufferDescriptor(pixels, Texture.Format.RGBA, Texture.Type.UBYTE, 1, 0, 0, widthPx, Executor { it.run() }) { done.countDown() }
                    )
                }
                stage.renderer.endFrame()
            }
            stage.engine.flushAndWait()
            if (!done.await(10, TimeUnit.SECONDS)) { Log.w(TAG, "snapshot: pixels never came"); return null }

            // An off-screen swap chain hands rows back top first, as a Bitmap wants them.
            val upright = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
            pixels.rewind()
            upright.copyPixelsFromBuffer(pixels)
            if (isBlank(upright)) { Log.w(TAG, "snapshot: blank ${widthPx}x$heightPx"); return null }
            return Result(upright, widthPx.toFloat() / heightPx)
        } finally {
            swapChain?.let { stage.engine.destroySwapChain(it) }
            stage.engine.flushAndWait()
            stage.destroy()
        }
    }

    /** Nothing drawn at all (a file with no visible geometry). */
    private fun isBlank(bitmap: Bitmap): Boolean {
        val step = max(1, minOf(bitmap.width, bitmap.height) / 24)
        for (y in 0 until bitmap.height step step) for (x in 0 until bitmap.width step step) {
            if ((bitmap.getPixel(x, y) ushr 24) != 0) return false
        }
        return true
    }

    /** Half width and half height of a box with [half] extents after turning it [yaw]° then [pitch]°. */
    private fun turnedExtent(half: FloatArray, yaw: Float, pitch: Float): Pair<Float, Float> {
        val y = Math.toRadians(yaw.toDouble())
        val p = Math.toRadians(pitch.toDouble())
        val hw = abs(cos(y)) * half[0] + abs(sin(y)) * half[2]
        val depth = abs(sin(y)) * half[0] + abs(cos(y)) * half[2]
        val hh = abs(cos(p)) * half[1] + abs(sin(p)) * depth
        return hw.toFloat() to hh.toFloat()
    }
}

/**
 * The model itself, live: turned by [yawDegrees] / [pitchDegrees] and scaled by [zoom], which the
 * inspector's gestures drive. Plays the model's first animation if it has one. The engine starts
 * when this appears and is torn down when it leaves; [onLoaded] says when the first model frame is
 * on screen (false if the file couldn't be drawn).
 */
@Composable
fun DividerModelView(
    model: File,
    yawDegrees: Float,
    pitchDegrees: Float,
    zoom: Float,
    onLoaded: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val yaw by rememberUpdatedState(yawDegrees)
    val pitch by rememberUpdatedState(pitchDegrees)
    val scale by rememberUpdatedState(zoom)
    val loaded by rememberUpdatedState(onLoaded)
    var bytes by remember(model) { mutableStateOf<ByteBuffer?>(null) }
    LaunchedEffect(model) {
        val read = withContext(Dispatchers.IO) { runCatching { readModel(model) }.getOrNull() }
        if (read == null) loaded(false) else bytes = read
    }
    val data = bytes ?: return
    val textureView = remember(model) { mutableStateOf<TextureView?>(null) }

    AndroidView(
        factory = { context -> TextureView(context).also { textureView.value = it } },
        modifier = modifier
    )

    val view = textureView.value ?: return
    DisposableEffect(view, data) {
        Filament3D.init()
        val stage = runCatching { ModelStage(data) }.getOrNull()
        if (stage == null) {
            loaded(false)
            return@DisposableEffect onDispose { }
        }
        val animator = stage.asset.instance.animator
        val animation = animator.animationCount > 0
        val duration = if (animation) animator.getAnimationDuration(0).coerceAtLeast(0.01f) else 0f
        val fov = 30.0
        // Far enough back that the whole model fits whichever way it is turned.
        val distance = stage.radius / sin(Math.toRadians(fov / 2)) * 1.05
        stage.camera.lookAt(0.0, 0.0, distance, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0)

        var swapChain: SwapChain? = null
        var shown = false
        val ui = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK).apply { isOpaque = false }
        ui.renderCallback = object : UiHelper.RendererCallback {
            override fun onNativeWindowChanged(surface: Surface) {
                swapChain?.let { stage.engine.destroySwapChain(it) }
                swapChain = stage.engine.createSwapChain(surface, ui.swapChainFlags)
            }

            override fun onDetachedFromSurface() {
                swapChain?.let {
                    stage.engine.destroySwapChain(it)
                    stage.engine.flushAndWait()
                }
                swapChain = null
            }

            // The size can arrive as 0×0 while the dialog is still laying out; the frame loop
            // follows the view's real size instead.
            override fun onResized(width: Int, height: Int) {}
        }
        ui.attachTo(view)

        var sizedW = 0
        var sizedH = 0
        fun fitTo(width: Int, height: Int) {
            sizedW = width
            sizedH = height
            stage.view.viewport = Viewport(0, 0, width, height)
            stage.camera.setProjection(fov, width.toDouble() / height, 0.01 * stage.radius, distance + 4 * stage.radius, Camera.Fov.VERTICAL)
        }

        val start = System.nanoTime()
        val choreographer = Choreographer.getInstance()
        val frame = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                choreographer.postFrameCallback(this)
                val chain = swapChain ?: return
                if (!ui.isReadyToRender || view.width <= 0 || view.height <= 0) return
                if (view.width != sizedW || view.height != sizedH) fitTo(view.width, view.height)
                if (animation) {
                    animator.applyAnimation(0, ((frameTimeNanos - start) / 1e9f) % duration)
                    animator.updateBoneMatrices()
                }
                stage.pose(yaw, pitch, scale)
                if (stage.renderer.beginFrame(chain, frameTimeNanos)) {
                    stage.renderer.render(stage.view)
                    stage.renderer.endFrame()
                    if (!shown) {
                        shown = true
                        loaded(true)
                    }
                }
            }
        }
        choreographer.postFrameCallback(frame)

        onDispose {
            choreographer.removeFrameCallback(frame)
            ui.detach()
            swapChain?.let { stage.engine.destroySwapChain(it) }
            stage.engine.flushAndWait()
            stage.destroy()
        }
    }
}
