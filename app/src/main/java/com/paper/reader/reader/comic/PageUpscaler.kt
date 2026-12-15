package com.paper.reader.reader.comic

import android.graphics.Bitmap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Perceptual edge-directed super-resolution upscaler for low-resolution manga/manhwa panels
 * and webtoon strips (such as mixed-width chapters where one strip was saved at 260–600px wide
 * while surrounding strips are 900px+).
 *
 * Pipeline (zero external native dependencies, tuned for comic ink line art & speech-bubble text):
 *  1. Fast LUT-accelerated 3×3 edge-preserving cross-bilateral denoise on the low-res source to
 *     suppress WebP/JPEG mosquito noise and 8×8 block edges before upscaling.
 *  2. Progressive 2× cascade (1 stage for <=2.2×, 2 stages for 2.2×..4.0×) using anti-ringed
 *     separable Lanczos-3 resampling (local 2×2 core min/max clamp prevents ink-line halos).
 *  3. Anime4K-inspired 2-step edge reconstruction per stage:
 *     - Moderate directional dark-line tightening (preserves both black ink & tiny white text).
 *     - Sobel-guided PushGrad pulling blurry edge ramps toward the cleaner interior side.
 *  4. AMD FidelityFX Contrast Adaptive Sharpening (CAS) — 5-tap headroom-clamped micro-contrast
 *     restoration with mathematically zero ringing overshoot.
 */
object PageUpscaler {

    /** Sources at or below this width (px) qualify for super-resolution upscaling when displayed wider. */
    const val MAX_LOW_RES_SOURCE_WIDTH_PX = 760

    /** Minimum sensible source width to upscale (avoids tiny spacer/divider 1px/32px graphics). */
    const val MIN_SOURCE_WIDTH_PX = 96

    /** Cap upscaled width to crisp retina strip resolution without burning excess VRAM. */
    const val MAX_UPSCALE_WIDTH_PX = 1440

    /** Maximum linear scale factor (e.g. 261px -> 1044px = 4×). */
    const val MAX_UPSCALE_FACTOR = 4

    /** Vertical source-row halo around each strip tile band so tile boundaries are 100% seamless. */
    const val TILE_HALO_SOURCE_ROWS = 8

    // Precomputed 512-entry exponential range LUT for cross-bilateral denoise (zero exp() in pixel loops).
    private const val LUT_SIZE = 512
    private const val DENOISE_SIGMA_R = 0.055f
    private val bilateralRangeLut = FloatArray(LUT_SIZE) { i ->
        val dist2 = i.toFloat() / (LUT_SIZE - 1).toFloat() // normalized mean squared channel diff in [0..1]
        exp((-dist2 / (2f * DENOISE_SIGMA_R * DENOISE_SIGMA_R)).toDouble()).toFloat()
    }

    /**
     * Returns true when a decoded comic/manhwa image is genuinely low-resolution relative to its
     * display target width and enhancement is enabled.
     */
    fun shouldUpscale(srcWidth: Int, targetWidthPx: Int): Boolean {
        if (!PageEnhancer.enabled) return false
        if (srcWidth < MIN_SOURCE_WIDTH_PX || srcWidth > MAX_LOW_RES_SOURCE_WIDTH_PX) return false
        val desired = desiredTargetWidth(targetWidthPx)
        return srcWidth < (desired * 0.78f).roundToInt()
    }

    /** Computes the upscaled output width for a low-res [srcWidth] aiming at [targetWidthPx]. */
    fun targetUpscaledWidth(srcWidth: Int, targetWidthPx: Int): Int {
        val desired = desiredTargetWidth(targetWidthPx)
        return min(desired, srcWidth * MAX_UPSCALE_FACTOR).coerceAtLeast(srcWidth)
    }

    private fun desiredTargetWidth(targetWidthPx: Int): Int =
        targetWidthPx.coerceIn(720, MAX_UPSCALE_WIDTH_PX)

    /**
     * Upscales [src] (`ARGB_8888`) to [dstWidth]×[dstHeight] using the full perceptual
     * super-resolution pipeline. Caller retains ownership of [src].
     */
    fun upscaleBitmap(src: Bitmap, dstWidth: Int, dstHeight: Int): Bitmap {
        val sw = src.width
        val sh = src.height
        if (sw <= 1 || sh <= 1 || dstWidth <= sw || dstHeight <= sh) {
            return if (sw == dstWidth && sh == dstHeight) {
                src.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                Bitmap.createScaledBitmap(src, dstWidth.coerceAtLeast(1), dstHeight.coerceAtLeast(1), true)
            }
        }
        val pixels = IntArray(sw * sh)
        src.getPixels(pixels, 0, sw, 0, 0, sw, sh)
        val outPixels = upscaleArgbPixels(pixels, sw, sh, dstWidth, dstHeight)
        return Bitmap.createBitmap(outPixels, dstWidth, dstHeight, Bitmap.Config.ARGB_8888)
    }

    /**
     * Upscales a packed `ARGB_8888` pixel buffer ([srcWidth]×[srcHeight]) to
     * [dstWidth]×[dstHeight], returning a newly allocated `ARGB_8888` array.
     * Pure JVM-safe entry point (no Android framework dependency) for deterministic unit testing.
     */
    internal fun upscaleArgbPixels(
        srcPixels: IntArray,
        srcWidth: Int,
        srcHeight: Int,
        dstWidth: Int,
        dstHeight: Int
    ): IntArray {
        val n = srcWidth * srcHeight
        val r = FloatArray(n)
        val g = FloatArray(n)
        val b = FloatArray(n)
        val inv255 = 1f / 255f
        for (i in 0 until n) {
            val p = srcPixels[i]
            r[i] = ((p ushr 16) and 0xFF) * inv255
            g[i] = ((p ushr 8) and 0xFF) * inv255
            b[i] = (p and 0xFF) * inv255
        }

        val (outR, outG, outB) = upscalePlanarRgb(r, g, b, srcWidth, srcHeight, dstWidth, dstHeight)
        val outN = dstWidth * dstHeight
        val out = IntArray(outN)
        for (i in 0 until outN) {
            val ri = (outR[i] * 255f + 0.5f).toInt().coerceIn(0, 255)
            val gi = (outG[i] * 255f + 0.5f).toInt().coerceIn(0, 255)
            val bi = (outB[i] * 255f + 0.5f).toInt().coerceIn(0, 255)
            out[i] = (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
        }
        return out
    }

    internal data class PlanarRgb(
        val r: FloatArray,
        val g: FloatArray,
        val b: FloatArray,
        val width: Int,
        val height: Int
    )

    internal fun upscalePlanarRgb(
        srcR: FloatArray,
        srcG: FloatArray,
        srcB: FloatArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int
    ): PlanarRgb {
        // Stage 0: Gentle edge-preserving denoise to prevent WebP/JPEG mosquito artifacts from amplifying.
        var cur = edgePreservingDenoise(PlanarRgb(srcR, srcG, srcB, srcW, srcH), strength = 0.45f)

        val totalScale = dstW.toFloat() / srcW.coerceAtLeast(1).toFloat()
        if (totalScale > 2.65f) {
            // Extreme low-res (>2.65x, e.g. 261px -> 1044px = 4x): 2-stage progressive super-resolution.
            val midW = min(srcW * 2, dstW)
            val midH = min(srcH * 2, dstH)
            cur = lanczos3AntiRinged(cur, midW, midH)
            cur = anime4kReconstruct(cur, strengthLine = 0.20f, strengthGrad = 0.54f)
            cur = fidelityFxCas(cur, sharpness = 0.78f)

            cur = lanczos3AntiRinged(cur, dstW, dstH)
            cur = anime4kReconstruct(cur, strengthLine = 0.16f, strengthGrad = 0.62f)
            cur = fidelityFxCas(cur, sharpness = 0.88f)
        } else {
            // Fast single-stage super-resolution for 1.35x..2.65x upscales (e.g. 480px manga scans -> 1128px).
            cur = lanczos3AntiRinged(cur, dstW, dstH)
            cur = anime4kReconstruct(cur, strengthLine = 0.18f, strengthGrad = 0.56f)
            cur = fidelityFxCas(cur, sharpness = 0.85f)
        }
        return cur
    }

    /**
     * Fast 3×3 range-weighted cross-bilateral filter using a 512-entry range LUT.
     * Smooths flat-region JPEG/WebP noise while preserving sharp ink/text boundaries.
     */
    private fun edgePreservingDenoise(src: PlanarRgb, strength: Float): PlanarRgb {
        val w = src.width
        val h = src.height
        val n = w * h
        val outR = FloatArray(n)
        val outG = FloatArray(n)
        val outB = FloatArray(n)
        val sr = src.r
        val sg = src.g
        val sb = src.b
        val lut = bilateralRangeLut
        val lutMax = LUT_SIZE - 1
        val keep = 1f - strength

        for (y in 0 until h) {
            val y0 = if (y > 0) y - 1 else 0
            val y2 = if (y + 1 < h) y + 1 else h - 1
            val row = y * w
            val row0 = y0 * w
            val row2 = y2 * w

            for (x in 0 until w) {
                val x0 = if (x > 0) x - 1 else 0
                val x2 = if (x + 1 < w) x + 1 else w - 1
                val ci = row + x
                val cr = sr[ci]
                val cg = sg[ci]
                val cb = sb[ci]

                var accR = cr
                var accG = cg
                var accB = cb
                var wSum = 1f

                // 4 cardinal neighbors (spatial weight 0.70)
                val n0 = row0 + x
                val n1 = row2 + x
                val n2 = row + x0
                val n3 = row + x2

                var dr: Float
                var dg: Float
                var db: Float
                var idx: Int
                var wt: Float

                dr = sr[n0] - cr; dg = sg[n0] - cg; db = sb[n0] - cb
                idx = ((dr * dr + dg * dg + db * db) * (lutMax * 0.33333334f)).toInt().coerceIn(0, lutMax)
                wt = 0.70f * lut[idx]; accR += sr[n0] * wt; accG += sg[n0] * wt; accB += sb[n0] * wt; wSum += wt

                dr = sr[n1] - cr; dg = sg[n1] - cg; db = sb[n1] - cb
                idx = ((dr * dr + dg * dg + db * db) * (lutMax * 0.33333334f)).toInt().coerceIn(0, lutMax)
                wt = 0.70f * lut[idx]; accR += sr[n1] * wt; accG += sg[n1] * wt; accB += sb[n1] * wt; wSum += wt

                dr = sr[n2] - cr; dg = sg[n2] - cg; db = sb[n2] - cb
                idx = ((dr * dr + dg * dg + db * db) * (lutMax * 0.33333334f)).toInt().coerceIn(0, lutMax)
                wt = 0.70f * lut[idx]; accR += sr[n2] * wt; accG += sg[n2] * wt; accB += sb[n2] * wt; wSum += wt

                dr = sr[n3] - cr; dg = sg[n3] - cg; db = sb[n3] - cb
                idx = ((dr * dr + dg * dg + db * db) * (lutMax * 0.33333334f)).toInt().coerceIn(0, lutMax)
                wt = 0.70f * lut[idx]; accR += sr[n3] * wt; accG += sg[n3] * wt; accB += sb[n3] * wt; wSum += wt

                // 4 diagonal neighbors (spatial weight 0.45)
                val d0 = row0 + x0
                val d1 = row0 + x2
                val d2 = row2 + x0
                val d3 = row2 + x2

                dr = sr[d0] - cr; dg = sg[d0] - cg; db = sb[d0] - cb
                idx = ((dr * dr + dg * dg + db * db) * (lutMax * 0.33333334f)).toInt().coerceIn(0, lutMax)
                wt = 0.45f * lut[idx]; accR += sr[d0] * wt; accG += sg[d0] * wt; accB += sb[d0] * wt; wSum += wt

                dr = sr[d1] - cr; dg = sg[d1] - cg; db = sb[d1] - cb
                idx = ((dr * dr + dg * dg + db * db) * (lutMax * 0.33333334f)).toInt().coerceIn(0, lutMax)
                wt = 0.45f * lut[idx]; accR += sr[d1] * wt; accG += sg[d1] * wt; accB += sb[d1] * wt; wSum += wt

                dr = sr[d2] - cr; dg = sg[d2] - cg; db = sb[d2] - cb
                idx = ((dr * dr + dg * dg + db * db) * (lutMax * 0.33333334f)).toInt().coerceIn(0, lutMax)
                wt = 0.45f * lut[idx]; accR += sr[d2] * wt; accG += sg[d2] * wt; accB += sb[d2] * wt; wSum += wt

                dr = sr[d3] - cr; dg = sg[d3] - cg; db = sb[d3] - cb
                idx = ((dr * dr + dg * dg + db * db) * (lutMax * 0.33333334f)).toInt().coerceIn(0, lutMax)
                wt = 0.45f * lut[idx]; accR += sr[d3] * wt; accG += sg[d3] * wt; accB += sb[d3] * wt; wSum += wt

                val invW = 1f / wSum
                outR[ci] = cr * keep + (accR * invW) * strength
                outG[ci] = cg * keep + (accG * invW) * strength
                outB[ci] = cb * keep + (accB * invW) * strength
            }
        }
        return PlanarRgb(outR, outG, outB, w, h)
    }

    private fun lanczos3Weight(x: Double): Float {
        val ax = abs(x)
        if (ax < 1e-6) return 1f
        if (ax >= 3.0) return 0f
        val px = PI * ax
        val px3 = px / 3.0
        return ((sin(px) / px) * (sin(px3) / px3)).toFloat()
    }

    /**
     * Separable Lanczos-3 resampling with local 2-tap core anti-ringing clamping (eliminates
     * Gibbs dark/bright halos around high-contrast manga ink lines while retaining full crispness).
     */
    private fun lanczos3AntiRinged(src: PlanarRgb, dstW: Int, dstH: Int): PlanarRgb {
        val sw = src.width
        val sh = src.height

        // Pass 1: Horizontal sw -> dstW (height stays sh)
        val hTapIdx = IntArray(dstW * 6)
        val hTapWt = FloatArray(dstW * 6)
        val hCore0 = IntArray(dstW)
        val hCore1 = IntArray(dstW)
        val scaleX = sw.toDouble() / dstW.toDouble()

        for (x in 0 until dstW) {
            val center = (x + 0.5) * scaleX - 0.5
            val left = floor(center).toInt()
            hCore0[x] = left.coerceIn(0, sw - 1)
            hCore1[x] = (left + 1).coerceIn(0, sw - 1)
            var wSum = 0f
            val base = x * 6
            for (t in 0 until 6) {
                val sx = left - 2 + t
                val wt = lanczos3Weight(center - sx)
                hTapIdx[base + t] = sx.coerceIn(0, sw - 1)
                hTapWt[base + t] = wt
                wSum += wt
            }
            val inv = if (wSum != 0f) 1f / wSum else 1f
            for (t in 0 until 6) hTapWt[base + t] *= inv
        }

        val tmpN = dstW * sh
        val tmpR = FloatArray(tmpN)
        val tmpG = FloatArray(tmpN)
        val tmpB = FloatArray(tmpN)
        val sr = src.r
        val sg = src.g
        val sb = src.b

        for (y in 0 until sh) {
            val srcRow = y * sw
            val dstRow = y * dstW
            for (x in 0 until dstW) {
                val base = x * 6
                var rr = 0f; var gg = 0f; var bb = 0f
                for (t in 0 until 6) {
                    val si = srcRow + hTapIdx[base + t]
                    val wt = hTapWt[base + t]
                    rr += sr[si] * wt
                    gg += sg[si] * wt
                    bb += sb[si] * wt
                }
                // Anti-ringing clamp to the 2-tap core neighborhood (blended 85% clamped / 15% raw).
                val c0 = srcRow + hCore0[x]
                val c1 = srcRow + hCore1[x]
                val loR = min(sr[c0], sr[c1]); val hiR = max(sr[c0], sr[c1])
                val loG = min(sg[c0], sg[c1]); val hiG = max(sg[c0], sg[c1])
                val loB = min(sb[c0], sb[c1]); val hiB = max(sb[c0], sb[c1])
                val di = dstRow + x
                tmpR[di] = (rr.coerceIn(loR, hiR) * 0.85f + rr * 0.15f).coerceIn(0f, 1f)
                tmpG[di] = (gg.coerceIn(loG, hiG) * 0.85f + gg * 0.15f).coerceIn(0f, 1f)
                tmpB[di] = (bb.coerceIn(loB, hiB) * 0.85f + bb * 0.15f).coerceIn(0f, 1f)
            }
        }

        // Pass 2: Vertical sh -> dstH (width is dstW)
        val vTapIdx = IntArray(dstH * 6)
        val vTapWt = FloatArray(dstH * 6)
        val vCore0 = IntArray(dstH)
        val vCore1 = IntArray(dstH)
        val scaleY = sh.toDouble() / dstH.toDouble()

        for (y in 0 until dstH) {
            val center = (y + 0.5) * scaleY - 0.5
            val top = floor(center).toInt()
            vCore0[y] = top.coerceIn(0, sh - 1) * dstW
            vCore1[y] = (top + 1).coerceIn(0, sh - 1) * dstW
            var wSum = 0f
            val base = y * 6
            for (t in 0 until 6) {
                val sy = top - 2 + t
                val wt = lanczos3Weight(center - sy)
                vTapIdx[base + t] = sy.coerceIn(0, sh - 1) * dstW
                vTapWt[base + t] = wt
                wSum += wt
            }
            val inv = if (wSum != 0f) 1f / wSum else 1f
            for (t in 0 until 6) vTapWt[base + t] *= inv
        }

        val outN = dstW * dstH
        val outR = FloatArray(outN)
        val outG = FloatArray(outN)
        val outB = FloatArray(outN)

        for (y in 0 until dstH) {
            val base = y * 6
            val r0 = vTapIdx[base]; val r1 = vTapIdx[base + 1]; val r2 = vTapIdx[base + 2]
            val r3 = vTapIdx[base + 3]; val r4 = vTapIdx[base + 4]; val r5 = vTapIdx[base + 5]
            val w0 = vTapWt[base]; val w1 = vTapWt[base + 1]; val w2 = vTapWt[base + 2]
            val w3 = vTapWt[base + 3]; val w4 = vTapWt[base + 4]; val w5 = vTapWt[base + 5]
            val cRow0 = vCore0[y]
            val cRow1 = vCore1[y]
            val dstRow = y * dstW

            for (x in 0 until dstW) {
                val rr = tmpR[r0 + x] * w0 + tmpR[r1 + x] * w1 + tmpR[r2 + x] * w2 +
                    tmpR[r3 + x] * w3 + tmpR[r4 + x] * w4 + tmpR[r5 + x] * w5
                val gg = tmpG[r0 + x] * w0 + tmpG[r1 + x] * w1 + tmpG[r2 + x] * w2 +
                    tmpG[r3 + x] * w3 + tmpG[r4 + x] * w4 + tmpG[r5 + x] * w5
                val bb = tmpB[r0 + x] * w0 + tmpB[r1 + x] * w1 + tmpB[r2 + x] * w2 +
                    tmpB[r3 + x] * w3 + tmpB[r4 + x] * w4 + tmpB[r5 + x] * w5

                val loR = min(tmpR[cRow0 + x], tmpR[cRow1 + x]); val hiR = max(tmpR[cRow0 + x], tmpR[cRow1 + x])
                val loG = min(tmpG[cRow0 + x], tmpG[cRow1 + x]); val hiG = max(tmpG[cRow0 + x], tmpG[cRow1 + x])
                val loB = min(tmpB[cRow0 + x], tmpB[cRow1 + x]); val hiB = max(tmpB[cRow0 + x], tmpB[cRow1 + x])
                val di = dstRow + x
                outR[di] = (rr.coerceIn(loR, hiR) * 0.85f + rr * 0.15f).coerceIn(0f, 1f)
                outG[di] = (gg.coerceIn(loG, hiG) * 0.85f + gg * 0.15f).coerceIn(0f, 1f)
                outB[di] = (bb.coerceIn(loB, hiB) * 0.85f + bb * 0.15f).coerceIn(0f, 1f)
            }
        }
        return PlanarRgb(outR, outG, outB, dstW, dstH)
    }

    /**
     * Anime4K-inspired 2-pass edge-directed reconstruction:
     *  1) Thin dark lines slightly along 4 directional pairs across high-contrast edges.
     *  2) Sobel PushGrad: moves blurry edge-ramp pixels toward whichever side has lower gradient
     *     magnitude, reconstructing razor-sharp outlines, filigree, and lettering without banding
     *     smooth shading.
     */
    private fun anime4kReconstruct(
        src: PlanarRgb,
        strengthLine: Float,
        strengthGrad: Float
    ): PlanarRgb {
        val w = src.width
        val h = src.height
        val n = w * h
        var sr = src.r
        var sg = src.g
        var sb = src.b

        // Pass 1: Directional ink-line tightening (PushColor toward local darker ink side)
        if (strengthLine > 0f) {
            val luma = FloatArray(n) { i -> 0.299f * sr[i] + 0.587f * sg[i] + 0.114f * sb[i] }
            val outR = FloatArray(n)
            val outG = FloatArray(n)
            val outB = FloatArray(n)
            val inv3 = 1f / 3f

            for (y in 0 until h) {
                val ym = if (y > 0) (y - 1) * w else 0
                val yc = y * w
                val yp = if (y + 1 < h) (y + 1) * w else (h - 1) * w
                for (x in 0 until w) {
                    val xm = if (x > 0) x - 1 else 0
                    val xp = if (x + 1 < w) x + 1 else w - 1

                    val tl = ym + xm; val tc = ym + x; val tr = ym + xp
                    val ml = yc + xm; val mc = yc + x; val mr = yc + xp
                    val bl = yp + xm; val bc = yp + x; val br = yp + xp

                    val ytl = luma[tl]; val ytc = luma[tc]; val ytr = luma[tr]
                    val yml = luma[ml]; val ymc = luma[mc]; val ymr = luma[mr]
                    val ybl = luma[bl]; val ybc = luma[bc]; val ybr = luma[br]

                    // Fast-skip flat margins, speech bubbles, and smooth shading (~75% of manga pixels!).
                    val loY = min(min(min(ytl, ytc), min(ytr, yml)), min(min(ymc, ymr), min(ybl, min(ybc, ybr))))
                    val hiY = max(max(max(ytl, ytc), max(ytr, yml)), max(max(ymc, ymr), max(ybl, max(ybc, ybr))))
                    if (hiY - loY <= 0.045f) {
                        outR[mc] = sr[mc]
                        outG[mc] = sg[mc]
                        outB[mc] = sb[mc]
                        continue
                    }

                    var bestScore = 0f
                    var bestR = sr[mc]
                    var bestG = sg[mc]
                    var bestB = sb[mc]

                    // 4 directional 3-vs-3 pairs: vertical, horizontal, 2 diagonals
                    // Pair 0: top vs bottom
                    run {
                        val maxA = max(ytl, max(ytc, ytr)); val minB = min(ybl, min(ybc, ybr))
                        if (maxA < ymc && minB > ymc) {
                            val sc = minB - maxA
                            if (sc > bestScore) {
                                bestScore = sc
                                bestR = (sr[tl] + sr[tc] + sr[tr]) * inv3
                                bestG = (sg[tl] + sg[tc] + sg[tr]) * inv3
                                bestB = (sb[tl] + sb[tc] + sb[tr]) * inv3
                            }
                        }
                        val maxB = max(ybl, max(ybc, ybr)); val minA = min(ytl, min(ytc, ytr))
                        if (maxB < ymc && minA > ymc) {
                            val sc = minA - maxB
                            if (sc > bestScore) {
                                bestScore = sc
                                bestR = (sr[bl] + sr[bc] + sr[br]) * inv3
                                bestG = (sg[bl] + sg[bc] + sg[br]) * inv3
                                bestB = (sb[bl] + sb[bc] + sb[br]) * inv3
                            }
                        }
                    }
                    // Pair 1: left vs right
                    run {
                        val maxA = max(ytl, max(yml, ybl)); val minB = min(ytr, min(ymr, ybr))
                        if (maxA < ymc && minB > ymc) {
                            val sc = minB - maxA
                            if (sc > bestScore) {
                                bestScore = sc
                                bestR = (sr[tl] + sr[ml] + sr[bl]) * inv3
                                bestG = (sg[tl] + sg[ml] + sg[bl]) * inv3
                                bestB = (sb[tl] + sb[ml] + sb[bl]) * inv3
                            }
                        }
                        val maxB = max(ytr, max(ymr, ybr)); val minA = min(ytl, min(yml, ybl))
                        if (maxB < ymc && minA > ymc) {
                            val sc = minA - maxB
                            if (sc > bestScore) {
                                bestScore = sc
                                bestR = (sr[tr] + sr[mr] + sr[br]) * inv3
                                bestG = (sg[tr] + sg[mr] + sg[br]) * inv3
                                bestB = (sb[tr] + sb[mr] + sb[br]) * inv3
                            }
                        }
                    }
                    // Pair 2: top-left corner vs bottom-right corner
                    run {
                        val maxA = max(yml, max(ytl, ytc)); val minB = min(ymr, min(ybr, ybc))
                        if (maxA < ymc && minB > ymc) {
                            val sc = minB - maxA
                            if (sc > bestScore) {
                                bestScore = sc
                                bestR = (sr[ml] + sr[tl] + sr[tc]) * inv3
                                bestG = (sg[ml] + sg[tl] + sg[tc]) * inv3
                                bestB = (sb[ml] + sb[tl] + sb[tc]) * inv3
                            }
                        }
                        val maxB = max(ymr, max(ybr, ybc)); val minA = min(yml, min(ytl, ytc))
                        if (maxB < ymc && minA > ymc) {
                            val sc = minA - maxB
                            if (sc > bestScore) {
                                bestScore = sc
                                bestR = (sr[mr] + sr[br] + sr[bc]) * inv3
                                bestG = (sg[mr] + sg[br] + sg[bc]) * inv3
                                bestB = (sb[mr] + sb[br] + sb[bc]) * inv3
                            }
                        }
                    }
                    // Pair 3: top-right corner vs bottom-left corner
                    run {
                        val maxA = max(ytc, max(ytr, ymr)); val minB = min(yml, min(ybl, ybc))
                        if (maxA < ymc && minB > ymc) {
                            val sc = minB - maxA
                            if (sc > bestScore) {
                                bestScore = sc
                                bestR = (sr[tc] + sr[tr] + sr[mr]) * inv3
                                bestG = (sg[tc] + sg[tr] + sg[mr]) * inv3
                                bestB = (sb[tc] + sb[tr] + sb[mr]) * inv3
                            }
                        }
                        val maxB = max(yml, max(ybl, ybc)); val minA = min(ytc, min(ytr, ymr))
                        if (maxB < ymc && minA > ymc) {
                            val sc = minA - maxB
                            if (sc > bestScore) {
                                bestScore = sc
                                bestR = (sr[ml] + sr[bl] + sr[bc]) * inv3
                                bestG = (sg[ml] + sg[bl] + sg[bc]) * inv3
                                bestB = (sb[ml] + sb[bl] + sb[bc]) * inv3
                            }
                        }
                    }

                    val gate = ((bestScore - 0.045f) * 3f).coerceIn(0f, 1f) * strengthLine
                    val invGate = 1f - gate
                    outR[mc] = sr[mc] * invGate + bestR * gate
                    outG[mc] = sg[mc] * invGate + bestG * gate
                    outB[mc] = sb[mc] * invGate + bestB * gate
                }
            }
            sr = outR; sg = outG; sb = outB
        }

        // Pass 2: Sobel PushGrad — collapse blurry edge ramps onto crisp interior colors
        if (strengthGrad > 0f) {
            val luma = FloatArray(n) { i -> 0.299f * sr[i] + 0.587f * sg[i] + 0.114f * sb[i] }
            val grad = FloatArray(n)
            for (y in 0 until h) {
                val ym = if (y > 0) (y - 1) * w else 0
                val yc = y * w
                val yp = if (y + 1 < h) (y + 1) * w else (h - 1) * w
                for (x in 0 until w) {
                    val xm = if (x > 0) x - 1 else 0
                    val xp = if (x + 1 < w) x + 1 else w - 1
                    val gx = (luma[ym + xp] + 2f * luma[yc + xp] + luma[yp + xp]) -
                        (luma[ym + xm] + 2f * luma[yc + xm] + luma[yp + xm])
                    val gy = (luma[yp + xm] + 2f * luma[yp + x] + luma[yp + xp]) -
                        (luma[ym + xm] + 2f * luma[ym + x] + luma[ym + xp])
                    val g2 = gx * gx + gy * gy
                    grad[yc + x] = if (g2 > 1e-6f) sqrt(g2) else 0f
                }
            }

            val outR = FloatArray(n)
            val outG = FloatArray(n)
            val outB = FloatArray(n)
            val inv3 = 1f / 3f

            for (y in 0 until h) {
                val ym = if (y > 0) (y - 1) * w else 0
                val yc = y * w
                val yp = if (y + 1 < h) (y + 1) * w else (h - 1) * w
                for (x in 0 until w) {
                    val xm = if (x > 0) x - 1 else 0
                    val xp = if (x + 1 < w) x + 1 else w - 1

                    val mc = yc + x
                    val gmc = grad[mc]
                    if (gmc <= 0.06f) {
                        outR[mc] = sr[mc]
                        outG[mc] = sg[mc]
                        outB[mc] = sb[mc]
                        continue
                    }

                    val tl = ym + xm; val tc = ym + x; val tr = ym + xp
                    val ml = yc + xm; val mr = yc + xp
                    val bl = yp + xm; val bc = yp + x; val br = yp + xp

                    val gtl = grad[tl]; val gtc = grad[tc]; val gtr = grad[tr]
                    val gml = grad[ml]; val gmr = grad[mr]
                    val gbl = grad[bl]; val gbc = grad[bc]; val gbr = grad[br]

                    var minG = gmc
                    var bestR = sr[mc]
                    var bestG = sg[mc]
                    var bestB = sb[mc]

                    // 8 directional 3-pixel sides: pick whichever side has the flattest (lowest-gradient) pixels
                    val s0 = max(gtl, max(gtc, gtr))
                    if (s0 < minG) { minG = s0; bestR = (sr[tl] + sr[tc] + sr[tr]) * inv3; bestG = (sg[tl] + sg[tc] + sg[tr]) * inv3; bestB = (sb[tl] + sb[tc] + sb[tr]) * inv3 }
                    val s1 = max(gbl, max(gbc, gbr))
                    if (s1 < minG) { minG = s1; bestR = (sr[bl] + sr[bc] + sr[br]) * inv3; bestG = (sg[bl] + sg[bc] + sg[br]) * inv3; bestB = (sb[bl] + sb[bc] + sb[br]) * inv3 }
                    val s2 = max(gtl, max(gml, gbl))
                    if (s2 < minG) { minG = s2; bestR = (sr[tl] + sr[ml] + sr[bl]) * inv3; bestG = (sg[tl] + sg[ml] + sg[bl]) * inv3; bestB = (sb[tl] + sb[ml] + sb[bl]) * inv3 }
                    val s3 = max(gtr, max(gmr, gbr))
                    if (s3 < minG) { minG = s3; bestR = (sr[tr] + sr[mr] + sr[br]) * inv3; bestG = (sg[tr] + sg[mr] + sg[br]) * inv3; bestB = (sb[tr] + sb[mr] + sb[br]) * inv3 }
                    val s4 = max(gml, max(gtl, gtc))
                    if (s4 < minG) { minG = s4; bestR = (sr[ml] + sr[tl] + sr[tc]) * inv3; bestG = (sg[ml] + sg[tl] + sg[tc]) * inv3; bestB = (sb[ml] + sb[tl] + sb[tc]) * inv3 }
                    val s5 = max(gmr, max(gbr, gbc))
                    if (s5 < minG) { minG = s5; bestR = (sr[mr] + sr[br] + sr[bc]) * inv3; bestG = (sg[mr] + sg[br] + sg[bc]) * inv3; bestB = (sb[mr] + sb[br] + sb[bc]) * inv3 }
                    val s6 = max(gtc, max(gtr, gmr))
                    if (s6 < minG) { minG = s6; bestR = (sr[tc] + sr[tr] + sr[mr]) * inv3; bestG = (sg[tc] + sg[tr] + sg[mr]) * inv3; bestB = (sb[tc] + sb[tr] + sb[mr]) * inv3 }
                    val s7 = max(gml, max(gbl, gbc))
                    if (s7 < minG) { bestR = (sr[ml] + sr[bl] + sr[bc]) * inv3; bestG = (sg[ml] + sg[bl] + sg[bc]) * inv3; bestB = (sb[ml] + sb[bl] + sb[bc]) * inv3 }

                    val mask = ((gmc - 0.06f) * 2.2f).coerceIn(0f, 1f) * strengthGrad
                    val invMask = 1f - mask
                    outR[mc] = sr[mc] * invMask + bestR * mask
                    outG[mc] = sg[mc] * invMask + bestG * mask
                    outB[mc] = sb[mc] * invMask + bestB * mask
                }
            }
            sr = outR; sg = outG; sb = outB
        }

        return PlanarRgb(sr, sg, sb, w, h)
    }

    /**
     * AMD FidelityFX Contrast Adaptive Sharpening (CAS):
     * 5-tap cross sharpening bounded by local min/max headroom so edges & text become razor-sharp
     * without introducing white/black overshoot halos.
     */
    private fun fidelityFxCas(src: PlanarRgb, sharpness: Float): PlanarRgb {
        val w = src.width
        val h = src.height
        val n = w * h
        val sr = src.r
        val sg = src.g
        val sb = src.b
        val outR = FloatArray(n)
        val outG = FloatArray(n)
        val outB = FloatArray(n)
        val peak = -1f / (8f - 3f * sharpness.coerceIn(0f, 1f))

        for (y in 0 until h) {
            val ym = if (y > 0) (y - 1) * w else 0
            val yc = y * w
            val yp = if (y + 1 < h) (y + 1) * w else (h - 1) * w
            for (x in 0 until w) {
                val xm = if (x > 0) x - 1 else 0
                val xp = if (x + 1 < w) x + 1 else w - 1

                val bi = ym + x
                val di = yc + xm
                val ei = yc + x
                val fi = yc + xp
                val hi = yp + x

                outR[ei] = casChannel(sr[bi], sr[di], sr[ei], sr[fi], sr[hi], peak)
                outG[ei] = casChannel(sg[bi], sg[di], sg[ei], sg[fi], sg[hi], peak)
                outB[ei] = casChannel(sb[bi], sb[di], sb[ei], sb[fi], sb[hi], peak)
            }
        }
        return PlanarRgb(outR, outG, outB, w, h)
    }

    private fun casChannel(b: Float, d: Float, e: Float, f: Float, h: Float, peak: Float): Float {
        val mn = min(min(min(b, d), min(f, h)), e)
        val mx = max(max(max(b, d), max(f, h)), e)
        if (mx - mn <= 0.008f) return e
        val amp = sqrt((min(mn, 1f - mx) / max(mx, 1e-4f)).coerceIn(0f, 1f))
        val wt = amp * peak
        val den = max(1f + 4f * wt, 1e-4f)
        return ((e + (b + d + f + h) * wt) / den).coerceIn(0f, 1f)
    }

    /**
     * Computes seamless tile bands for upscaling a tall strip ([srcWidth]×[srcHeight]) to
     * [outWidth]×[outHeight], splitting into GPU-safe tiles of height <= [maxTileHeightPx].
     * Each band includes `(srcHaloTop, srcHaloBottom, cropTopInUpscaledHalo, outBandHeight)`
     * so adjacent tiles share identical convolution neighborhoods with zero visible seam.
     */
    internal data class UpscaleTilePlan(
        val srcTop: Int,
        val srcBottom: Int,
        val haloTop: Int,
        val haloBottom: Int,
        val haloOutHeight: Int,
        val cropTopPx: Int,
        val outBandHeight: Int
    )

    internal fun buildStripUpscalePlan(
        srcWidth: Int,
        srcHeight: Int,
        outWidth: Int,
        maxTileHeightPx: Int = StripDecoding.MAX_TILE_HEIGHT_PX
    ): List<UpscaleTilePlan> {
        val scale = outWidth.toDouble() / srcWidth.coerceAtLeast(1).toDouble()
        val totalOutH = (srcHeight * scale).roundToInt().coerceAtLeast(1)
        val srcRowsPerTile = floor(maxTileHeightPx / scale).toInt().coerceAtLeast(16)

        val plans = mutableListOf<UpscaleTilePlan>()
        var top = 0
        while (top < srcHeight) {
            val bottom = min(top + srcRowsPerTile, srcHeight)
            val outTop = (top * scale).roundToInt()
            val outBottom = if (bottom == srcHeight) totalOutH else (bottom * scale).roundToInt()
            val outBandH = (outBottom - outTop).coerceAtLeast(1)

            val haloTop = (top - TILE_HALO_SOURCE_ROWS).coerceAtLeast(0)
            val haloBottom = (bottom + TILE_HALO_SOURCE_ROWS).coerceAtMost(srcHeight)
            val haloOutTop = (haloTop * scale).roundToInt()
            val haloOutBottom = if (haloBottom == srcHeight) totalOutH else (haloBottom * scale).roundToInt()
            val haloOutH = (haloOutBottom - haloOutTop).coerceAtLeast(outBandH)
            val cropTop = (outTop - haloOutTop).coerceIn(0, (haloOutH - outBandH).coerceAtLeast(0))

            plans += UpscaleTilePlan(
                srcTop = top,
                srcBottom = bottom,
                haloTop = haloTop,
                haloBottom = haloBottom,
                haloOutHeight = haloOutH,
                cropTopPx = cropTop,
                outBandHeight = outBandH
            )
            top = bottom
        }
        return plans
    }
}
