package com.paper.reader.reader.comic

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.min

/** Pages drawn at least this much larger than their source pixels get sharpened. */
private const val MIN_SHARPEN_SCALE = 1.15f
private const val SHARPEN_AMOUNT = 0.9f
/** Differences below this (of 1.0) are treated as grain/compression noise and left alone. */
private const val SHARPEN_THRESHOLD = 0.025f

/**
 * Thresholded unsharp mask: out = px + amount × (px − 3×3 blur) where the difference is above
 * the noise threshold. Taps are spaced by the upscale factor so they span an enlarged edge, are
 * clamped to the layer, and fall back to the centre pixel over transparent (letterbox) areas so
 * page borders don't get halos.
 */
private const val SHARPEN_AGSL = """
uniform shader image;
uniform float2 size;
uniform float radius;
uniform float amount;
uniform float threshold;

half4 main(float2 c) {
    half4 p = image.eval(c);
    half3 sum = half3(0.0);
    for (int dy = -1; dy <= 1; dy++) {
        for (int dx = -1; dx <= 1; dx++) {
            float2 q = clamp(c + float2(float(dx), float(dy)) * radius, float2(0.5), size - float2(0.5));
            half4 s = image.eval(q);
            sum += mix(p.rgb, s.rgb, s.a);
        }
    }
    half3 d = p.rgb - sum / 9.0;
    half3 mask = step(half3(threshold), abs(d));
    return half4(clamp(p.rgb + half(amount) * d * mask, half3(0.0), half3(p.a)), p.a);
}
"""

/**
 * Sharpens a page image that is drawn larger than its [sourceWidth]×[sourceHeight] pixels
 * (fit inside this layer), on the GPU at screen resolution. A [sourceHeight] of 0 means the
 * page fills the layer's width (the continuous strip). No-op below Android 13, when the page
 * is shown at or below its native size, or when enhancement is turned off.
 */
@Composable
fun Modifier.pageSharpening(sourceWidth: Int, sourceHeight: Int): Modifier {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !PageEnhancer.enabled) return this
    val shader = remember { SharpenShader() }
    return graphicsLayer {
        val widthScale = if (sourceWidth > 0) size.width / sourceWidth else 0f
        val scale = if (sourceHeight > 0) min(widthScale, size.height / sourceHeight) else widthScale
        renderEffect = if (scale >= MIN_SHARPEN_SCALE && size.width > 0f && size.height > 0f) {
            shader.effect(size.width, size.height, radius = scale.coerceIn(1f, 3f))
        } else {
            null
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class SharpenShader {
    private val shader = RuntimeShader(SHARPEN_AGSL).apply {
        setFloatUniform("amount", SHARPEN_AMOUNT)
        setFloatUniform("threshold", SHARPEN_THRESHOLD)
    }

    fun effect(width: Float, height: Float, radius: Float): androidx.compose.ui.graphics.RenderEffect {
        shader.setFloatUniform("size", width, height)
        shader.setFloatUniform("radius", radius)
        return RenderEffect.createRuntimeShaderEffect(shader, "image").asComposeRenderEffect()
    }
}
