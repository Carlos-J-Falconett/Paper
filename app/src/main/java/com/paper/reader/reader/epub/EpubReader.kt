package com.paper.reader.reader.epub

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import android.os.SystemClock
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.math.abs
import com.paper.reader.core.model.LineSpacingPreset
import com.paper.reader.core.model.ReaderFontFamily
import com.paper.reader.core.model.ReaderTextAlign
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.network.ManifestResponseDto
import com.paper.reader.core.network.MediaServerClient
import com.paper.reader.core.network.ServerException
import com.paper.reader.core.storage.EpubChapterItem
import com.paper.reader.core.storage.EpubPackageMetadata
import com.paper.reader.core.storage.LocalEpubArchive
import com.paper.reader.core.storage.LocalEpubPackage
import com.paper.reader.core.storage.StreamedBookDiskCache
import com.paper.reader.core.ui.PaperLoadingIndicator
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperPalette
import com.paper.reader.reader.common.BoundaryNavigationContainer
import com.paper.reader.reader.common.LocalPageTurnController
import com.paper.reader.reader.common.LocalPageTurnOptions
import com.paper.reader.reader.common.LocalReaderChromeToggle
import com.paper.reader.reader.common.OpenBookSpineCrease
import com.paper.reader.reader.common.PageFlipOverlay
import com.paper.reader.reader.common.PageFlipSnapshot
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * How a chapter is laid out: [columns] screen-sized pages side by side (1 on a phone/cover,
 * 2 on a foldable's inner screen), or 0 for one continuous vertical scroll, plus typography
 * and screen-adaptive margin parameters.
 */
data class EpubLayout(
    val columns: Int,
    val pageFlipAnimation: Boolean = false,
    val fontFamily: ReaderFontFamily = ReaderFontFamily.SERIF,
    val lineHeight: Float = LineSpacingPreset.BALANCED.multiplier,
    val horizontalMarginDp: Int = 24,
    val verticalMarginDp: Int = 24,
    val columnGapDp: Int = 56,
    /** Caps prose measure on wide screens when in single-column or scroll mode (0 = fill width). */
    val maxSingleColumnWidthDp: Int = 0,
    val textAlign: ReaderTextAlign = ReaderTextAlign.JUSTIFY,
    /** Hide translator credit, Discord/Patreon promo, and aggregator banners at chapter boundaries. */
    val skipPromoPages: Boolean = true
) {
    val isPaged: Boolean get() = columns > 0
}

/** One-shot jump request to an exact EPUB chapter + fractional page (e.g. tapping a bookmark). */
data class EpubBookmarkJump(
    val seq: Int,
    val spineIndex: Int,
    val fraction: Float
)

/** The book's neighbours in its series, for turning past the first or last chapter. */
data class EpubNavigation(
    val previousItemTitle: String?,
    val nextItemTitle: String?,
    val onPreviousItem: () -> Unit,
    val onNextItem: () -> Unit,
    /** Page within the current chapter, and the chapter's page count. */
    val onChapterPage: (page: Int, count: Int) -> Unit = { _, _ -> },
    /** Words on the page about to be reported by [onChapterPage] (native reader only). */
    val onPageWords: (words: Int) -> Unit = {},
    /** Optional initial fractional position (0..1) inside the opening spine chapter (e.g. from a bookmark). */
    val initialChapterFraction: Float = 0f,
    /** Optional live jump request inside the already-open EPUB. */
    val bookmarkJump: EpubBookmarkJump? = null,
    /** Reports the book's ordered chapter list once parsed, for the reader's Chapter Picker. */
    val onChaptersResolved: (List<EpubChapterItem>) -> Unit = {}
)

/**
 * Paper CSS (04-reader-implementations.md §8) in the active theme's colors, plus the paging script.
 *
 * Paged chapters are laid out in CSS columns one screen high and moved sideways a screen at a time;
 * the body is the scroller (overflow hidden, turned from script) so the WebView never zooms out to
 * fit the columns. Every tap, swipe and arrow press is sent to Kotlin (`PaperBridge.turn`), which
 * decides whether to move within the chapter (`__paper.go`) or cross to the next chapter or book,
 * so all inputs share one set of rules.
 */
internal object EpubWebViewStyling {
    private fun hex(color: Color): String = String.format("#%06X", color.toArgb() and 0xFFFFFF)

    fun css(layout: EpubLayout, palette: PaperPalette): String {
        val fontRule = when (layout.fontFamily) {
            ReaderFontFamily.SERIF -> "font-family: ui-serif, Georgia, serif !important;"
            ReaderFontFamily.SANS -> "font-family: -apple-system, Roboto, sans-serif !important;"
            ReaderFontFamily.MONO -> "font-family: ui-monospace, monospace !important;"
            ReaderFontFamily.PUBLISHER -> "font-family: ui-serif, Georgia, serif;"
        }
        val alignRule = when (layout.textAlign) {
            ReaderTextAlign.JUSTIFY -> "text-align: justify; hyphens: auto;"
            ReaderTextAlign.LEFT -> "text-align: left; hyphens: none;"
        }
        val lineHeightStr = String.format(java.util.Locale.US, "%.2f", layout.lineHeight)
        val hMargin = layout.horizontalMarginDp.coerceIn(8, 80)
        val vMargin = layout.verticalMarginDp.coerceIn(10, 64)
        val maxMeasure = layout.maxSingleColumnWidthDp
        val constrainMeasure = maxMeasure > 0 && layout.columns <= 1
        val horizPadExpr = if (constrainMeasure) {
            "max(${hMargin}px, calc((100% - ${maxMeasure}px) / 2))"
        } else {
            "${hMargin}px"
        }
        val safeGap = maxOf(layout.columnGapDp, hMargin + 16)
        val gapExpr = if (constrainMeasure) {
            "max(${safeGap}px, calc(100% - ${maxMeasure}px))"
        } else {
            "${safeGap}px"
        }

        val pageHex = hex(palette.readingPage)
        val inkHex = hex(palette.ink)
        val base = "html, body { background: $pageHex !important; background-color: $pageHex !important; " +
            "color: $inkHex !important; -webkit-text-fill-color: $inkHex !important; }" +
            "html { margin: 0 !important; padding: 0 !important; " +
            (if (palette.isDark) "color-scheme: dark !important; " else "") + "}" +
            "body { $fontRule line-height: $lineHeightStr; margin: 0 !important; " +
            "padding: ${vMargin}px $horizPadExpr ${vMargin + 24}px !important; $alignRule }" +
            "body > div, body > section, body > article, body > main { max-width: none !important; width: auto !important; " +
            "height: auto !important; max-height: none !important; overflow: visible !important; " +
            "break-inside: auto !important; page-break-inside: auto !important; " +
            "margin-left: 0 !important; margin-right: 0 !important; padding-left: 0 !important; padding-right: 0 !important; }" +
            "p, li, blockquote, dd { line-height: $lineHeightStr; }" +
            "img, svg, video { max-width: 100% !important; height: auto !important; }"
        val fontOverride = if (layout.fontFamily != ReaderFontFamily.PUBLISHER) {
            "body p, body div, body span, body li, body blockquote { $fontRule }"
        } else {
            ""
        }
        // Books often hard-code dark text or white boxes; in dark mode force crisp white words on
        // dark grey paper while keeping images and SVGs in their full original colors.
        val dark = if (palette.isDark) {
            "body *:not(img):not(svg):not(svg *):not(video):not(canvas) { color: inherit !important; " +
                "-webkit-text-fill-color: $inkHex !important; background-color: transparent !important; " +
                "background-image: none !important; border-color: ${hex(palette.quietText)} !important; " +
                "text-shadow: none !important; }"
        } else {
            ""
        }
        val linkHex = hex(palette.accentTeal)
        val links = "a, a * { color: $linkHex !important; -webkit-text-fill-color: $linkHex !important; }"
        // `--paper-h` is the real window height, set by the script: `vh` can resolve to 0 inside
        // the embedded WebView, which collapsed every image to nothing.
        // Paged mode translates `body` inside `html { overflow: hidden }` instead of relying on
        // `body.scrollLeft`, so Blink never clips the trailing padding or drops an odd last column
        // in two-column foldable layouts.
        val paged = if (layout.isPaged) {
            val imgVertReserve = vMargin * 2 + 24
            "html { width: 100% !important; height: 100% !important; overflow: hidden !important; touch-action: none; " +
                "user-select: none; -webkit-user-select: none; }" +
                "body { display: block !important; position: static !important; " +
                "width: 100% !important; max-width: none !important; " +
                "height: var(--paper-h, 100vh) !important; min-height: 0 !important; max-height: none !important; " +
                "box-sizing: border-box !important; overflow: visible !important; " +
                "column-width: auto !important; -webkit-column-width: auto !important; " +
                "column-count: ${layout.columns} !important; -webkit-column-count: ${layout.columns} !important; " +
                "column-gap: $gapExpr !important; -webkit-column-gap: $gapExpr !important; " +
                "column-fill: auto !important; " +
                "padding: ${vMargin}px $horizPadExpr ${vMargin + 8}px !important; will-change: transform; " +
                "user-select: none; -webkit-user-select: none; }" +
                "img, svg, video { max-height: calc(var(--paper-h, 100vh) - ${imgVertReserve}px) !important; " +
                "max-width: 100% !important; width: auto !important; height: auto !important; " +
                "object-fit: contain; break-inside: avoid; }"
        } else {
            "html { height: auto !important; overflow-y: auto !important; overflow-x: hidden !important; touch-action: auto; }" +
                "body { display: block !important; height: auto !important; overflow: visible !important; " +
                "transform: none !important; transition: none !important; }"
        }
        return base + fontOverride + dark + links + paged
    }

    private const val PAGING_JS = """
(function(cfg){
  var B = window.PaperBridge;
  if (window.__paper) { window.__paper.recheck(); return; }
  function boot() {
    if (window.__paper) { window.__paper.recheck(); return; }
    var root = document.documentElement;
    var body = document.body || document.getElementsByTagName('body')[0] || root;
    if (!body) return;
    var paged = cfg.cols > 0;
    var isXml = (document.contentType || '').indexOf('xml') >= 0;
    function mkEl(tag) {
      return isXml && document.createElementNS
        ? document.createElementNS('http://www.w3.org/1999/xhtml', tag)
        : document.createElement(tag);
    }
    var m = document.querySelector('meta[name=viewport]');
    if (!m) { m = mkEl('meta'); m.setAttribute('name', 'viewport'); (document.head || root).appendChild(m); }
    m.setAttribute('content', 'width=device-width,initial-scale=1,minimum-scale=1,maximum-scale=1');
    function fit() {
      var h = window.innerHeight || root.clientHeight || 0;
      if (h > 0) root.style.setProperty('--paper-h', h + 'px');
    }
    function padLeft() { return parseFloat(getComputedStyle(body).paddingLeft) || 0; }
    function step() {
      if (!paged) return Math.max(1, window.innerHeight * 0.9);
      var s = getComputedStyle(body);
      return Math.max(1, body.clientWidth - (parseFloat(s.paddingLeft) || 0) - (parseFloat(s.paddingRight) || 0) + (parseFloat(s.columnGap) || 0));
    }
    function maxScrollY() {
      return Math.max(0, (document.scrollingElement || root).scrollHeight - window.innerHeight);
    }
    function count() {
      if (paged) {
        var cw = body.clientWidth || window.innerWidth || 1;
        var sw = body.scrollWidth;
        var lastEl = body.lastElementChild;
        if (lastEl) {
          var bodyRect = body.getBoundingClientRect();
          var lastRect = lastEl.getBoundingClientRect();
          var edgeRight = (lastRect.right - bodyRect.left) + (parseFloat(getComputedStyle(body).paddingRight) || 0);
          if (edgeRight > sw) sw = edgeRight;
        }
        if (sw <= cw + 2) return 1;
        return Math.max(1, Math.ceil((sw - padLeft() - 2) / step()));
      }
      var mp = maxScrollY();
      return mp <= 1 ? 1 : Math.ceil(mp / step() - 0.01) + 1;
    }
    function curScrollPage() {
      var mp = maxScrollY(), c = count();
      if (mp <= 1) return 0;
      if (window.scrollY >= mp - 2) return c - 1;
      return Math.min(c - 1, Math.round(window.scrollY / step()));
    }
    var pageIdx = 0, tgt = null, settle = null, moved = false, last = { p: 0, c: 1 };
    function applyPage(i, smooth) {
      var c = count();
      pageIdx = Math.max(0, Math.min(c - 1, i));
      if (paged) {
        if (window.scrollX || window.scrollY) window.scrollTo(0, 0);
        var x = pageIdx * step();
        body.style.transition = smooth ? 'transform 220ms cubic-bezier(0.22, 1, 0.36, 1)' : 'none';
        body.style.transform = 'translate3d(' + (-x) + 'px, 0, 0)';
      } else {
        var y = Math.min(maxScrollY(), Math.max(0, pageIdx * step()));
        window.scrollTo({ top: y, behavior: smooth ? 'smooth' : 'auto' });
      }
    }
    function report() {
      var c = count();
      var p = paged ? Math.max(0, Math.min(c - 1, pageIdx)) : (tgt != null ? Math.min(c - 1, tgt) : curScrollPage());
      pageIdx = p;
      last = { p: p, c: c };
      if (B) B.onPages(cfg.token, p, c);
    }
    // Each press moves one page from the previous press's target, so quick presses add up.
    function go(d, smooth, flipToken) {
      moved = true;
      var c = count();
      var base = paged ? pageIdx : (tgt != null ? tgt : curScrollPage());
      var next = Math.max(0, Math.min(c - 1, base + d));
      tgt = next;
      applyPage(next, smooth !== false);
      report();
      if (flipToken && B && B.onFlipReady) {
        requestAnimationFrame(function () {
          requestAnimationFrame(function () { B.onFlipReady(flipToken); });
        });
      }
    }
    function goToHash(hash) {
      if (!hash) return;
      var id = hash.charAt(0) === '#' ? hash.slice(1) : hash;
      var el = document.getElementById(id) || document.querySelector('[name="' + id.replace(/"/g, '') + '"]');
      if (!el) return;
      if (paged) {
        var br = body.getBoundingClientRect();
        var er = el.getBoundingClientRect();
        var targetPage = Math.max(0, Math.floor((er.left - br.left - padLeft() + 4) / step()));
        moved = true;
        applyPage(targetPage, false);
        report();
      } else {
        el.scrollIntoView({ behavior: 'auto' });
        setTimeout(report, 60);
      }
    }
    document.addEventListener('click', function (e) {
      var a = e.target && e.target.closest ? e.target.closest('a[href]') : null;
      if (!a) return;
      var href = a.getAttribute('href') || '';
      if (href.charAt(0) === '#' && paged) {
        e.preventDefault();
        goToHash(href);
      }
    });
    function onScroll() {
      if (paged) return;
      clearTimeout(settle);
      settle = setTimeout(function () { tgt = null; report(); }, 160);
    }
    window.addEventListener('scroll', onScroll, { passive: true });
    function relayout() {
      fit();
      var frac = last.c > 1 ? last.p / (last.c - 1) : 0;
      requestAnimationFrame(function () {
        tgt = null;
        applyPage(Math.round(frac * (count() - 1)), false);
        report();
      });
    }
    function update(css, cols, tap, swipe, flip) {
      var frac = last.c > 1 ? last.p / (last.c - 1) : 0;
      var s = document.getElementById('paper-reader-style');
      if (!s) { s = mkEl('style'); s.id = 'paper-reader-style'; }
      (document.head || root).appendChild(s);
      s.textContent = css;
      var wasPaged = paged;
      cfg.cols = cols; cfg.tap = tap; cfg.swipe = swipe; cfg.flip = !!flip;
      paged = cols > 0;
      if (wasPaged && !paged) { body.style.transition = 'none'; body.style.transform = ''; }
      if (!wasPaged && paged) { window.scrollTo(0, 0); }
      fit();
      requestAnimationFrame(function () {
        tgt = null;
        applyPage(Math.round(frac * (count() - 1)), false);
        report();
      });
    }
    var sx = 0, sy = 0, st = 0, multi = false, tracking = false, dragging = false;
    document.addEventListener('touchstart', function (e) {
      if (e.touches.length > 1) { multi = true; dragging = false; return; }
      multi = false; tracking = true; dragging = false;
      var t = e.touches[0]; sx = t.clientX; sy = t.clientY; st = Date.now();
    }, { passive: true });
    document.addEventListener('touchmove', function (e) {
      if (!tracking || multi || !paged || !cfg.swipe || cfg.flip || e.touches.length !== 1) return;
      var t = e.touches[0], dx = t.clientX - sx, dy = t.clientY - sy;
      if (!dragging && Math.abs(dx) > 10 && Math.abs(dx) > Math.abs(dy) * 1.2) { dragging = true; }
      if (dragging) {
        var c = count();
        var atEdge = (pageIdx <= 0 && dx > 0) || (pageIdx >= c - 1 && dx < 0);
        var offset = atEdge ? dx * 0.25 : dx;
        body.style.transition = 'none';
        body.style.transform = 'translate3d(' + (-pageIdx * step() + offset) + 'px, 0, 0)';
      }
    }, { passive: true });
    document.addEventListener('touchcancel', function () {
      if (dragging) applyPage(pageIdx, true);
      tracking = false; dragging = false; multi = false;
    }, { passive: true });
    document.addEventListener('touchend', function (e) {
      // Two fingers down together (a pinch, or both sides pressed at once) never turn.
      if (multi) { if (e.touches.length === 0) multi = false; tracking = false; dragging = false; return; }
      if (!tracking || e.touches.length > 0 || !B) return;
      var wasDragging = dragging;
      tracking = false; dragging = false;
      var t = e.changedTouches[0], dx = t.clientX - sx, dy = t.clientY - sy, dt = Math.max(1, Date.now() - st);
      var threshold = Math.min(48, Math.max(28, window.innerWidth * 0.10));
      var isFastFlick = Math.abs(dx) > 20 && Math.abs(dx) / dt > 0.28;
      if (paged && cfg.swipe && !cfg.flip && (Math.abs(dx) > threshold || isFastFlick) && Math.abs(dx) > Math.abs(dy) * 1.15) {
        B.turn(dx < 0 ? 1 : -1);
        return;
      }
      if (wasDragging) {
        applyPage(pageIdx, true);
        return;
      }
      if (Math.abs(dx) < 10 && Math.abs(dy) < 10 && dt < 400 &&
          !(e.target && e.target.closest && e.target.closest('a'))) {
        var w = window.innerWidth, h = window.innerHeight;
        if (cfg.tap && t.clientX < w / 3) {
          B.turn(-1);
        } else if (cfg.tap && t.clientX > w * 2 / 3) {
          B.turn(1);
        } else if (t.clientX >= w / 3 && t.clientX <= w * 2 / 3) {
          var topF = paged ? 0.15 : 0.28, botF = paged ? 0.85 : 0.72;
          if (t.clientY >= h * topF && t.clientY <= h * botF && B.toggleChrome) {
            B.toggleChrome();
          }
        }
      }
    }, { passive: true });
    window.addEventListener('resize', relayout);
    function start() {
      fit();
      tgt = null;
      if (location.hash && !cfg.end) {
        goToHash(location.hash);
      } else {
        applyPage(cfg.end ? count() - 1 : 0, false);
        report();
      }
      if (cfg.flipToken && B && B.onFlipReady) {
        var ft = cfg.flipToken;
        cfg.flipToken = 0;
        requestAnimationFrame(function () {
          requestAnimationFrame(function () { B.onFlipReady(ft); });
        });
      }
    }
    // Late images/fonts change the page count; keep reporting (and stay on the last page when arriving backwards).
    function recheck() { fit(); if (cfg.end && !moved) start(); else report(); }
    window.__paper = { go: go, relayout: relayout, update: update, recheck: recheck, goToHash: goToHash };
    fit();
    requestAnimationFrame(start);
    window.addEventListener('load', recheck);
    if (document.fonts && document.fonts.ready) { document.fonts.ready.then(recheck); }
    if (typeof ResizeObserver !== 'undefined') {
      try { new ResizeObserver(function () { report(); }).observe(body); } catch (_) {}
    }
    setTimeout(recheck, 250);
    setTimeout(recheck, 800);
  }
  if (document.body || document.documentElement) { boot(); } else { document.addEventListener('DOMContentLoaded', boot, { once: true }); }
})"""

    private fun jsQuote(value: String): String = buildString(value.length + 2) {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\u2028' -> append("\\u2028")
                '\u2029' -> append("\\u2029")
                else -> append(ch)
            }
        }
        append('"')
    }

    private fun styleJs(css: String): String =
        "(function(){" +
            "var s=document.getElementById('paper-reader-style');" +
            "if(!s){" +
            "var xml=(document.contentType||'').indexOf('xml')>=0;" +
            "s=xml&&document.createElementNS?document.createElementNS('http://www.w3.org/1999/xhtml','style'):document.createElement('style');" +
            "s.id='paper-reader-style';" +
            "}" +
            "(document.head||document.documentElement).appendChild(s);" +
            "s.textContent=" + jsQuote(css) + ";" +
            "})();"

    /** Theme CSS plus the paging script for one chapter load ([token] tags its page reports). */
    fun injectJs(
        layout: EpubLayout,
        palette: PaperPalette,
        token: Int,
        startAtEnd: Boolean,
        tapToTurn: Boolean,
        swipeToTurn: Boolean,
        flipToken: Int = 0
    ): String {
        val flipSuffix = if (flipToken != 0) ",flipToken:$flipToken" else ""
        val cfg = "{cols:${layout.columns},token:$token,end:$startAtEnd,tap:$tapToTurn,swipe:$swipeToTurn,flip:${layout.pageFlipAnimation}$flipSuffix}"
        return styleJs(css(layout, palette)) + PAGING_JS + "($cfg);"
    }

    /** Updates theme, column layout, typography, and touch flags in-place without reloading or losing the page. */
    fun updateJs(
        layout: EpubLayout,
        palette: PaperPalette,
        tapToTurn: Boolean,
        swipeToTurn: Boolean
    ): String {
        val quotedCss = jsQuote(css(layout, palette))
        return "window.__paper&&window.__paper.update($quotedCss,${layout.columns},$tapToTurn,$swipeToTurn,${layout.pageFlipAnimation});"
    }

    const val LOCAL_VIRTUAL_HOST = "paper-epub.local"
}

/** JS → Kotlin calls from the chapter's paging script; always delivered on the main thread. */
private class EpubJsBridge(
    private val onPagesReported: (token: Int, page: Int, count: Int) -> Unit,
    private val onTurnRequested: (Int) -> Unit,
    private val onToggleChrome: () -> Unit,
    private val onFlipReady: (Int) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onPages(token: Int, page: Int, count: Int) {
        main.post { onPagesReported(token, page, count) }
    }

    @JavascriptInterface
    fun turn(delta: Int) {
        main.post { onTurnRequested(delta.coerceIn(-1, 1)) }
    }

    @JavascriptInterface
    fun toggleChrome() {
        main.post { onToggleChrome() }
    }

    @JavascriptInterface
    fun onFlipReady(flipToken: Int) {
        main.post { onFlipReady(flipToken) }
    }
}

private tailrec fun Context.findEpubActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findEpubActivity()
    else -> null
}

/**
 * Captures the live hardware-composited pixels of [view] using [PixelCopy] (which accurately
 * captures GPU-promoted CSS `translate3d` layers in Chromium WebView), falling back to a
 * software `view.draw(canvas)` when no Activity window is attached (e.g. headless tests).
 */
private fun captureWebViewHardwareSnapshot(view: WebView?, onCaptured: (Bitmap?) -> Unit) {
    val wv = view
    if (wv == null || wv.width <= 0 || wv.height <= 0) {
        onCaptured(null)
        return
    }
    val w = wv.width
    val h = wv.height
    val window = wv.context.findEpubActivity()?.window
    if (window != null && wv.isAttachedToWindow) {
        val decor = window.decorView
        val decorW = decor.width
        val decorH = decor.height
        if (decorW > 0 && decorH > 0) {
            val loc = IntArray(2)
            wv.getLocationInWindow(loc)
            val left = loc[0].coerceIn(0, (decorW - 1).coerceAtLeast(0))
            val top = loc[1].coerceIn(0, (decorH - 1).coerceAtLeast(0))
            val right = (loc[0] + w).coerceIn(left + 1, decorW)
            val bottom = (loc[1] + h).coerceIn(top + 1, decorH)
            val rect = Rect(left, top, right, bottom)
            // PixelCopy on Android 14+ GPU drivers requires ARGB_8888 and srcRect strictly within window surface.
            val bmp = runCatching { Bitmap.createBitmap(rect.width(), rect.height(), Bitmap.Config.ARGB_8888) }.getOrNull()
            if (bmp != null && rect.width() > 0 && rect.height() > 0) {
                val handler = Handler(Looper.getMainLooper())
                val requested = runCatching {
                    PixelCopy.request(window, rect, bmp, { result ->
                        if (result == PixelCopy.SUCCESS) {
                            onCaptured(bmp)
                        } else {
                            bmp.recycle()
                            onCaptured(captureWebViewSoftwareFallback(wv))
                        }
                    }, handler)
                }
                if (requested.isSuccess) return
                bmp.recycle()
            }
        }
    }
    onCaptured(captureWebViewSoftwareFallback(wv))
}

private fun captureWebViewSoftwareFallback(wv: WebView): Bitmap? = runCatching {
    val bmp = Bitmap.createBitmap(wv.width, wv.height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    wv.draw(canvas)
    bmp
}.getOrNull()

private fun urlsMatchChapter(finishedUrl: String?, expectedUrl: String): Boolean {
    if (finishedUrl.isNullOrBlank() || finishedUrl == "about:blank") return false
    val fPath = runCatching { Uri.parse(finishedUrl).path }.getOrNull()?.trimEnd('/')
    val ePath = runCatching { Uri.parse(expectedUrl).path }.getOrNull()?.trimEnd('/')
    if (fPath == null || ePath == null) {
        return finishedUrl.substringBefore('#') == expectedUrl.substringBefore('#')
    }
    return fPath == ePath
}

private fun decodePathSafe(path: String): String =
    runCatching { URLDecoder.decode(path.replace("+", "%2B"), "UTF-8") }.getOrDefault(path)

private fun encodeLocalChapterUrl(href: String): String {
    val encodedPath = href.trimStart('/')
        .split('/')
        .joinToString("/") { seg ->
            val raw = decodePathSafe(seg)
            URLEncoder.encode(raw, "UTF-8").replace("+", "%20")
        }
    return "https://${EpubWebViewStyling.LOCAL_VIRTUAL_HOST}/$encodedPath"
}

private data class ChapterPages(val token: Int, val page: Int, val count: Int)

/**
 * One chapter in a WebView, with page turning: within the chapter through the paging script, and
 * past its ends into the neighbouring chapter (landing on its last page when going backwards) or,
 * at the book's ends, the neighbouring book.
 */
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
private fun EpubChapterPane(
    spineIndex: Int,
    spineCount: Int,
    chapterUrl: String,
    /** Extra reload trigger (e.g. a refreshed manifest signature). */
    loadGeneration: Int,
    textScale: Float,
    layout: EpubLayout,
    navigation: EpubNavigation,
    onSpineIndexChanged: (Int) -> Unit,
    createClient: (onPageFinished: (WebView, String?) -> Unit) -> WebViewClient,
    modifier: Modifier = Modifier
) {
    val palette = PaperColors.palette
    val options = LocalPageTurnOptions.current
    val controller = LocalPageTurnController.current
    val toggleChrome = LocalReaderChromeToggle.current
    val latestToggleChrome by rememberUpdatedState(toggleChrome)
    val latestChapterUrl by rememberUpdatedState(chapterUrl)
    var webView by remember { mutableStateOf<WebView?>(null) }
    var loadToken by remember { mutableIntStateOf(0) }
    var pages by remember { mutableStateOf(ChapterPages(token = -1, page = 0, count = 0)) }
    // Keeps the loading veil up during initial load so dark mode never flashes white HTML,
    // without setting WebView alpha to 0 (which can throttle Chromium's requestAnimationFrame).
    var forceReveal by remember(loadToken) { mutableStateOf(false) }
    var lastAppliedStyleKey by remember { mutableStateOf("") }
    // Set to the target spine index when turning back into the previous chapter, so only that
    // chapter opens on its last page (a forward or menu jump never picks up stale state).
    var startAtEndForSpine by remember { mutableStateOf<Int?>(null) }
    // Active 3D page-flip overlay snapshot when BookPaging.PAGE_FLIP is active.
    var flipSnapshot by remember { mutableStateOf<PageFlipSnapshot?>(null) }
    var nextFlipToken by remember { mutableIntStateOf(1) }
    var pendingChapterFlipToken by remember { mutableIntStateOf(0) }
    var consumedChapterFlipToken by remember { mutableIntStateOf(0) }
    var isDraggingFlip by remember { mutableStateOf(false) }
    var dragCancelPending by remember { mutableStateOf(false) }
    var flipDragFraction by remember { mutableFloatStateOf(0f) }

    fun markFlipReady(readyToken: Int) {
        val currentSnap = flipSnapshot ?: return
        if (currentSnap.token != readyToken || currentSnap.readyToAnimate) return
        if (pendingChapterFlipToken == readyToken) pendingChapterFlipToken = 0
        flipSnapshot = currentSnap.copy(readyToAnimate = true)
    }
    val latestOnFlipReady by rememberUpdatedState<(Int) -> Unit> { readyToken -> markFlipReady(readyToken) }

    // Clear non-chapter-switch flip overlays if the URL changes externally (e.g. TOC link tap or reload).
    LaunchedEffect(loadToken, chapterUrl) {
        val snap = flipSnapshot
        if (snap != null && snap.token != pendingChapterFlipToken) {
            flipSnapshot = null
            isDraggingFlip = false
            flipDragFraction = 0f
        }
    }

    // Safety fallback in case Chromium delays requestAnimationFrame or a remote chapter loads slowly.
    LaunchedEffect(flipSnapshot?.token, flipSnapshot?.readyToAnimate) {
        val snap = flipSnapshot ?: return@LaunchedEffect
        if (!snap.readyToAnimate) {
            val timeoutMs = if (snap.token == pendingChapterFlipToken) 1_400L else 180L
            delay(timeoutMs)
            markFlipReady(snap.token)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            // Let NativeAllocationRegistry free snapshots once RenderThread finishes its frame.
            flipSnapshot = null
            pendingChapterFlipToken = 0
            isDraggingFlip = false
            flipDragFraction = 0f
        }
    }

    LaunchedEffect(loadToken) {
        delay(600L)
        forceReveal = true
    }

    val latestNavigation by rememberUpdatedState(navigation)
    val latestLayout by rememberUpdatedState(layout)
    val styleKey = "${layout.hashCode()}|${palette.hashCode()}|${options.tapToTurn}|${options.swipeToTurn}"
    val latestStyleKey by rememberUpdatedState(styleKey)
    val injection by rememberUpdatedState(
        { token: Int ->
            val openAtEnd = startAtEndForSpine == spineIndex
            val chapterFlipToken = if (pendingChapterFlipToken != 0 && pendingChapterFlipToken != consumedChapterFlipToken) {
                pendingChapterFlipToken.also { consumedChapterFlipToken = it }
            } else {
                0
            }
            EpubWebViewStyling.injectJs(
                layout = layout,
                palette = palette,
                token = token,
                startAtEnd = openAtEnd,
                tapToTurn = options.tapToTurn,
                swipeToTurn = options.swipeToTurn,
                flipToken = chapterFlipToken
            )
        }
    )
    val contentVisible = (pages.token == loadToken && pages.count > 0) || forceReveal

    fun captureAndFlip(
        dir: Int,
        isChapterSwitch: Boolean,
        interactiveDrag: Boolean = false,
        afterCapture: (flipToken: Int) -> Unit
    ) {
        val wv = webView
        val curLayout = latestLayout
        val useFlip = curLayout.isPaged && curLayout.pageFlipAnimation
        if (!useFlip || wv == null) {
            afterCapture(0)
            return
        }
        val token = nextFlipToken++
        if (nextFlipToken > 1_000_000) nextFlipToken = 1
        val isSpread = curLayout.columns >= 2
        val hadOverlay = flipSnapshot != null
        flipSnapshot = null
        isDraggingFlip = interactiveDrag
        dragCancelPending = false
        flipDragFraction = 0f
        val doCapture = {
            captureWebViewHardwareSnapshot(wv) { outgoingBmp ->
                if (outgoingBmp != null) {
                    if (isChapterSwitch) pendingChapterFlipToken = token
                    flipSnapshot = PageFlipSnapshot(
                        outgoing = outgoingBmp,
                        readyToAnimate = false,
                        direction = dir,
                        isSpread = isSpread,
                        token = token,
                        interactiveDrag = interactiveDrag,
                        cancelToOrigin = dragCancelPending
                    )
                } else {
                    isDraggingFlip = false
                }
                afterCapture(if (outgoingBmp != null) token else 0)
            }
        }
        // If an earlier flip overlay was visible, wait one frame so PixelCopy captures clean live text.
        if (hadOverlay) wv.post(doCapture) else doCapture()
    }

    val onTurn: (Int) -> Boolean = { delta ->
        val current = pages
        when {
            // Still laying out (or a chapter switch is under way): swallow the press.
            current.token != loadToken || current.count <= 0 -> true
            delta > 0 && current.page >= current.count - 1 -> false
            delta < 0 && current.page <= 0 -> false
            else -> {
                val dir = delta.coerceIn(-1, 1)
                pages = current.copy(page = (current.page + delta).coerceIn(0, current.count - 1))
                if (layout.isPaged && layout.pageFlipAnimation) {
                    val wv = webView
                    captureAndFlip(dir = dir, isChapterSwitch = false) { token ->
                        wv?.evaluateJavascript("window.__paper&&__paper.go($dir,false,$token)", null)
                    }
                } else {
                    webView?.evaluateJavascript("window.__paper&&__paper.go($dir,true,0)", null)
                }
                true
            }
        }
    }

    val interactiveFlipEnabled = layout.isPaged && layout.pageFlipAnimation && options.swipeToTurn
    val latestPages by rememberUpdatedState(pages)
    val latestLoadToken by rememberUpdatedState(loadToken)

    BoundaryNavigationContainer(
        // Crossing happens through page turns; the vertical pull would fight the WebView's scroll.
        isAtFirstPage = false,
        isAtLastPage = false,
        enabled = true,
        previousTitle = if (spineIndex > 0) "Chapter $spineIndex" else navigation.previousItemTitle,
        nextTitle = if (spineIndex < spineCount - 1) "Chapter ${spineIndex + 2}" else navigation.nextItemTitle,
        onNavigatePrevious = {
            if (spineIndex > 0) {
                val targetSpine = spineIndex - 1
                captureAndFlip(dir = -1, isChapterSwitch = true) {
                    startAtEndForSpine = targetSpine
                    onSpineIndexChanged(targetSpine)
                }
            } else {
                navigation.onPreviousItem()
            }
        },
        onNavigateNext = {
            if (spineIndex < spineCount - 1) {
                val targetSpine = spineIndex + 1
                captureAndFlip(dir = 1, isChapterSwitch = true) {
                    startAtEndForSpine = null
                    onSpineIndexChanged(targetSpine)
                }
            } else {
                navigation.onNextItem()
            }
        },
        onTurn = onTurn,
        // The WebView receives the touches; its script reports taps and swipes back as turns.
        handleTapZones = false,
        announceChapterSwitches = spineIndex <= 0 || spineIndex >= spineCount - 1,
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(PaperColors.ReadingPage)
                .pointerInput(interactiveFlipEnabled) {
                    if (!interactiveFlipEnabled) return@pointerInput
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val downTimeMs = SystemClock.uptimeMillis()
                        var totalDx = 0f
                        var totalDy = 0f
                        var dragging = false
                        var dragDir = 0
                        var startedInChapterDrag = false
                        var lastNonZeroDx = 0f

                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.count { it.pressed } > 1) {
                                if (startedInChapterDrag) {
                                    isDraggingFlip = false
                                    dragCancelPending = true
                                    flipSnapshot = flipSnapshot?.copy(cancelToOrigin = true)
                                }
                                return@awaitEachGesture
                            }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                if (dragging) {
                                    val elapsedMs = (SystemClock.uptimeMillis() - downTimeMs).coerceAtLeast(1L)
                                    val signedDx = -totalDx * dragDir
                                    val avgVel = signedDx / elapsedMs.toFloat()
                                    val recentForward = (-lastNonZeroDx * dragDir) > 8f
                                    val isFastFlick = avgVel > 0.30f && signedDx > slop * 1.4f
                                    val shouldCommit = flipDragFraction > 0.20f || isFastFlick ||
                                        (flipDragFraction > 0.06f && recentForward)
                                    if (startedInChapterDrag) {
                                        isDraggingFlip = false
                                        if (!shouldCommit) {
                                            dragCancelPending = true
                                            flipSnapshot = flipSnapshot?.copy(cancelToOrigin = true)
                                        }
                                    } else if (shouldCommit) {
                                        // Chapter-boundary drag: smoothly flip into the next/prev chapter.
                                        controller?.turn(dragDir)
                                    }
                                }
                                break
                            }

                            val delta = change.positionChange()
                            totalDx += delta.x
                            totalDy += delta.y
                            if (abs(delta.x) > 0.5f) lastNonZeroDx = delta.x

                            if (!dragging && abs(totalDx) > slop && abs(totalDx) > abs(totalDy) * 1.15f) {
                                dragging = true
                                dragDir = if (totalDx < 0f) 1 else -1
                                val cur = latestPages
                                val canStepInChapter = cur.token == latestLoadToken && cur.count > 0 &&
                                    ((dragDir > 0 && cur.page < cur.count - 1) || (dragDir < 0 && cur.page > 0))
                                if (canStepInChapter) {
                                    startedInChapterDrag = true
                                    pages = cur.copy(page = (cur.page + dragDir).coerceIn(0, cur.count - 1))
                                    val wv = webView
                                    captureAndFlip(dir = dragDir, isChapterSwitch = false, interactiveDrag = true) { token ->
                                        wv?.evaluateJavascript("window.__paper&&__paper.go($dragDir,false,$token)", null)
                                    }
                                }
                            }

                            if (dragging) {
                                change.consume()
                                val width = size.width.coerceAtLeast(1).toFloat()
                                val signedDx = -totalDx * dragDir
                                flipDragFraction = (signedDx / (width * 0.72f)).coerceIn(0f, 1f)
                            }
                        }
                    }
                }
        ) {
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .background(PaperColors.ReadingPage),
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(palette.readingPage.toArgb())
                        settings.apply {
                            javaScriptEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
                            domStorageEnabled = false
                            builtInZoomControls = false
                            displayZoomControls = false
                            textZoom = (textScale * 100f).roundToInt()
                        }
                        addJavascriptInterface(
                            EpubJsBridge(
                                onPagesReported = { token, page, count ->
                                    if (token == loadToken) {
                                        pages = ChapterPages(token, page, count)
                                        latestNavigation.onChapterPage(page, count)
                                    }
                                },
                                onTurnRequested = { delta -> controller?.turn(delta) },
                                onToggleChrome = { latestToggleChrome?.invoke() },
                                onFlipReady = { readyToken -> latestOnFlipReady(readyToken) }
                            ),
                            "PaperBridge"
                        )
                        webViewClient = createClient { view, finishedUrl ->
                            // Ignore about:blank or late callbacks from a previously unloaded chapter
                            // so a 1-page Index/Cover never spoofs page count onto a newly loaded chapter.
                            if (!urlsMatchChapter(finishedUrl, latestChapterUrl)) return@createClient
                            lastAppliedStyleKey = latestStyleKey
                            view.evaluateJavascript(injection(loadToken), null)
                            startAtEndForSpine = null
                        }
                        // Re-measure full screen height once immersive system bars finish hiding or on unfold.
                        addOnLayoutChangeListener { v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                            if ((right - left) != (oldRight - oldLeft) || (bottom - top) != (oldBottom - oldTop)) {
                                v.post {
                                    (v as? WebView)?.evaluateJavascript("window.__paper&&__paper.relayout()", null)
                                }
                            }
                        }
                        webView = this
                    }
                },
                update = { view ->
                    view.setBackgroundColor(palette.readingPage.toArgb())
                    val desiredZoom = (textScale * 100f).roundToInt()
                    if (view.settings.textZoom != desiredZoom) {
                        view.settings.textZoom = desiredZoom
                        // Re-measure pages once the new text size has laid out.
                        view.postDelayed({ view.evaluateJavascript("window.__paper&&__paper.relayout()", null) }, 180)
                    }
                    val chapterKey = "$loadGeneration|$chapterUrl"
                    if (view.tag != chapterKey) {
                        view.tag = chapterKey
                        lastAppliedStyleKey = styleKey
                        loadToken++
                        pages = ChapterPages(token = -1, page = 0, count = 0)
                        view.loadUrl(chapterUrl)
                    } else if (lastAppliedStyleKey != styleKey && pages.token == loadToken && pages.count > 0) {
                        lastAppliedStyleKey = styleKey
                        view.evaluateJavascript(
                            EpubWebViewStyling.updateJs(layout, palette, options.tapToTurn, options.swipeToTurn),
                            null
                        )
                    }
                }
            )

            if (layout.columns >= 2 && contentVisible) {
                OpenBookSpineCrease()
            }

            // Opaque paper veil while initial chapter HTML loads (keeps WebView alpha=1f so
            // Chromium never throttles requestAnimationFrame while hiding unstyled flash).
            if (!contentVisible && flipSnapshot == null) {
                Box(modifier = Modifier.fillMaxSize().background(PaperColors.ReadingPage))
            }

            flipSnapshot?.let { snap ->
                PageFlipOverlay(
                    snapshot = snap,
                    isDragging = isDraggingFlip,
                    dragFractionProvider = { flipDragFraction },
                    onFinished = { cancelled ->
                        if (cancelled) {
                            val backDir = -snap.direction
                            val cur = pages
                            if (cur.token == loadToken && cur.count > 0) {
                                pages = cur.copy(page = (cur.page + backDir).coerceIn(0, cur.count - 1))
                            }
                            webView?.evaluateJavascript("window.__paper&&__paper.go($backDir,false,0)", null)
                        }
                        if (flipSnapshot?.token == snap.token) {
                            flipSnapshot = null
                            isDraggingFlip = false
                            flipDragFraction = 0f
                        }
                    }
                )
            }
        }
    }
}

/**
 * Local EPUB reader backed by the native Compose [NativeEpubReaderView] & [BookFlipStage]:
 * - Opens the `.epub` archive directly via [LocalEpubArchive] without blocking on full-archive
 *   disk extraction.
 * - Pre-paginates the book in memory and decodes upcoming illustrations ahead of time so rapid
 *   page flips and chapter crossings run at 120fps with zero WebView stalls or snapshot races.
 */
@Composable
fun LocalEpubReaderView(
    chapterId: String,
    epubFile: File,
    extractDir: File,
    spineIndex: Int,
    textScale: Float,
    onSpineCountResolved: (Int) -> Unit,
    onSpineIndexChanged: (Int) -> Unit,
    layout: EpubLayout,
    navigation: EpubNavigation,
    modifier: Modifier = Modifier,
    highlightController: EpubHighlightController? = null
) {
    // Opened while the book was still on the shelf, when it was pulled out.
    var preloaded by remember(epubFile) { mutableStateOf(EpubPreloader.take(epubFile)) }
    var metadata by remember(epubFile) { mutableStateOf(preloaded?.metadata) }
    var archive by remember(epubFile) { mutableStateOf(preloaded?.archive) }
    var errorMessage by remember(epubFile) { mutableStateOf<String?>(null) }

    LaunchedEffect(epubFile) {
        // Still opening on the shelf's behalf: wait for it instead of unzipping twice.
        val ready = preloaded ?: EpubPreloader.awaitTake(epubFile)
        if (ready != null) {
            preloaded = ready
            archive = ready.archive
            metadata = ready.metadata
            onSpineCountResolved(ready.metadata.spine.size)
            navigation.onChaptersResolved(ready.metadata.chapters)
            return@LaunchedEffect
        }
        errorMessage = null
        try {
            val (openedArchive, meta) = withContext(Dispatchers.IO) {
                val epubArchive = LocalEpubArchive(epubFile)
                try {
                    val m = LocalEpubPackage.inspect(epubArchive)
                    coroutineContext.ensureActive()
                    epubArchive to m
                } catch (e: Throwable) {
                    epubArchive.close()
                    throw e
                }
            }
            if (meta.spine.isEmpty()) {
                openedArchive.close()
                errorMessage = "This EPUB has no linear readable chapters."
            } else {
                archive?.close()
                archive = openedArchive
                metadata = meta
                onSpineCountResolved(meta.spine.size)
                navigation.onChaptersResolved(meta.chapters)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorMessage = e.message ?: "Failed to open EPUB."
        }
    }

    DisposableEffect(epubFile) {
        onDispose {
            archive?.close()
            archive = null
        }
    }

    if (errorMessage != null) {
        EpubErrorState(message = errorMessage!!, onRetry = null, modifier = modifier)
        return
    }
    val meta = metadata
    val openArchive = archive
    if (meta == null || openArchive == null) {
        Box(modifier = modifier.fillMaxSize().background(PaperColors.ReadingPage), contentAlignment = Alignment.Center) {
            PaperLoadingIndicator()
        }
        return
    }

    val safeIndex = spineIndex.coerceIn(0, meta.spine.lastIndex)

    NativeEpubReaderView(
        archive = openArchive,
        metadata = meta,
        preloadedCache = preloaded?.takeIf { openArchive === it.archive }?.memoryCache,
        spineIndex = safeIndex,
        textScale = textScale,
        layout = layout,
        navigation = navigation,
        onSpineIndexChanged = onSpineIndexChanged,
        modifier = modifier,
        highlightController = highlightController
    )
}

/**
 * Streamed server EPUB reader:
 * - When [streamedBookCache] is provided, caches the whole `.epub` file into `cache/streamed-books/`
 *   and hands straight off to [LocalEpubReaderView] (native Compose pagination + 120fps [BookFlipStage]
 *   + instant subsequent opens with zero network stalls during fast page flips).
 * - Gracefully falls back to signed-URL chapter streaming if whole-book caching isn't available.
 */
@Composable
fun StreamedEpubReaderView(
    serverItemId: String,
    library: ServerLibrary,
    serverClient: MediaServerClient,
    spineIndex: Int,
    textScale: Float,
    onSpineCountResolved: (Int) -> Unit,
    onSpineIndexChanged: (Int) -> Unit,
    onServerError: (Throwable) -> Unit,
    layout: EpubLayout,
    navigation: EpubNavigation,
    modifier: Modifier = Modifier,
    streamedBookCache: StreamedBookDiskCache? = null,
    expectedFileSize: Long = 0L,
    highlightController: EpubHighlightController? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var cachedBookFile by remember(serverItemId, streamedBookCache) {
        mutableStateOf(
            streamedBookCache?.getCachedFile(serverItemId, "epub", expectedFileSize)
        )
    }
    var cacheProgress by remember(serverItemId) { mutableFloatStateOf(-1f) }
    var useStreamedFallback by remember(serverItemId, streamedBookCache) {
        mutableStateOf(streamedBookCache == null)
    }
    var cacheRetryNonce by remember(serverItemId) { mutableIntStateOf(0) }
    var cacheError by remember(serverItemId) { mutableStateOf<Pair<Boolean, String>?>(null) }

    LaunchedEffect(serverItemId, streamedBookCache, cacheRetryNonce) {
        val cache = streamedBookCache ?: return@LaunchedEffect
        if (cachedBookFile?.isFile == true) return@LaunchedEffect
        cacheError = null
        cacheProgress = 0f
        try {
            val file = cache.getOrCacheBook(
                itemId = serverItemId,
                library = library,
                extension = "epub",
                expectedSize = expectedFileSize,
                onProgress = { downloaded, total ->
                    if (total > 0L) {
                        cacheProgress = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                    }
                }
            )
            if (file != null && file.isFile) {
                cachedBookFile = file
            } else {
                useStreamedFallback = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is ServerException && e.affectsGlobalReachability) {
                onServerError(e)
                cacheError = true to (e.message ?: "Can't load EPUB from server.")
            } else {
                // Non-connectivity error (e.g. server doesn't expose /file): fall back cleanly to manifest streaming.
                useStreamedFallback = true
            }
        }
    }

    val readyFile = cachedBookFile
    if (readyFile != null && readyFile.isFile) {
        LocalEpubReaderView(
            chapterId = "stream-cached-$serverItemId",
            epubFile = readyFile,
            extractDir = readyFile.parentFile ?: context.cacheDir,
            spineIndex = spineIndex,
            textScale = textScale,
            onSpineCountResolved = onSpineCountResolved,
            onSpineIndexChanged = onSpineIndexChanged,
            layout = layout,
            navigation = navigation,
            modifier = modifier,
            highlightController = highlightController
        )
        return
    }

    if (!useStreamedFallback) {
        val err = cacheError
        if (err != null) {
            EpubErrorState(
                title = if (err.first) "Not Connected to Server" else null,
                message = if (err.first) {
                    "This book isn't downloaded on this device. Connect to your media server to read it, or download it while online."
                } else {
                    err.second
                },
                detail = if (err.first) err.second else null,
                onRetry = { cacheRetryNonce++ },
                modifier = modifier
            )
        } else {
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .background(PaperColors.ReadingPage),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    PaperLoadingIndicator()
                    val pct = (cacheProgress * 100f).roundToInt()
                    Text(
                        text = if (cacheProgress > 0.01f) "Caching book… $pct%" else "Opening book…",
                        fontFamily = PaperFonts.Literary,
                        fontSize = 14.sp,
                        color = PaperColors.QuietText
                    )
                }
            }
        }
        return
    }

    var manifest by remember(serverItemId) { mutableStateOf<ManifestResponseDto?>(null) }
    var manifestGeneration by remember(serverItemId) { mutableIntStateOf(0) }
    var resolvedBaseUrl by remember(serverItemId) { mutableStateOf("") }
    var errorMessage by remember(serverItemId) { mutableStateOf<String?>(null) }
    var isOfflineError by remember(serverItemId) { mutableStateOf(false) }
    var reloadNonce by remember(serverItemId) { mutableIntStateOf(0) }
    var retry403Count by remember(serverItemId, spineIndex) { mutableIntStateOf(0) }
    var lastManifestFetchMs by remember(serverItemId) { mutableStateOf(0L) }

    suspend fun fetchFreshManifest() {
        lastManifestFetchMs = System.currentTimeMillis()
        errorMessage = null
        isOfflineError = false
        try {
            val base = serverClient.resolvedBaseUrl()
            val m = serverClient.fetchManifest(serverItemId, library)
            val linearSpine = m.epub?.linearSpine.orEmpty()
            if (linearSpine.isEmpty() || m.links?.contents.isNullOrBlank()) {
                errorMessage = "Server EPUB manifest has no readable chapters."
            } else {
                resolvedBaseUrl = base
                manifest = m
                manifestGeneration++
                onSpineCountResolved(linearSpine.size)
                navigation.onChaptersResolved(
                    linearSpine.mapIndexed { idx, item ->
                        EpubChapterItem(
                            spineIndex = idx,
                            title = item.href?.substringAfterLast('/')?.substringBeforeLast('.')
                                ?.takeIf { it.isNotBlank() && !it.all(Char::isDigit) }
                                ?: "Chapter ${idx + 1}"
                        )
                    }
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onServerError(e)
            isOfflineError = e is ServerException && e.affectsGlobalReachability
            errorMessage = e.message ?: "Can't load EPUB from server."
        }
    }

    LaunchedEffect(serverItemId, reloadNonce) {
        fetchFreshManifest()
    }

    // Proactively refresh manifest when expiry is under 120 seconds (03 §6)
    LaunchedEffect(manifest, spineIndex) {
        val expiresEpochSec = manifest?.links?.expires ?: return@LaunchedEffect
        if (expiresEpochSec > 0L) {
            val nowSec = System.currentTimeMillis() / 1000L
            // Cooldown stops a refresh loop when the server issues short-lived signatures.
            val sinceLastFetchMs = System.currentTimeMillis() - lastManifestFetchMs
            if (expiresEpochSec - nowSec < 120L && sinceLastFetchMs > 30_000L) {
                fetchFreshManifest()
            }
        }
    }

    if (errorMessage != null) {
        EpubErrorState(
            title = if (isOfflineError) "Not Connected to Server" else null,
            message = if (isOfflineError) {
                "This book isn't downloaded on this device. Connect to your media server to read it, or download it while online."
            } else {
                errorMessage!!
            },
            detail = if (isOfflineError) errorMessage else null,
            onRetry = { reloadNonce++ },
            modifier = modifier
        )
        return
    }

    val currentManifest = manifest
    if (currentManifest == null) {
        Box(modifier = modifier.fillMaxSize().background(PaperColors.ReadingPage), contentAlignment = Alignment.Center) {
            PaperLoadingIndicator()
        }
        return
    }

    val linearSpine = remember(currentManifest) {
        currentManifest.epub?.linearSpine.orEmpty()
    }
    val safeIndex = spineIndex.coerceIn(0, linearSpine.lastIndex.coerceAtLeast(0))
    val contentsBase = currentManifest.links?.contents.orEmpty()
    val chapterUrl = remember(resolvedBaseUrl, contentsBase, linearSpine, safeIndex) {
        MediaServerClient.buildSignedEpubChapterUrl(
            baseServerUrl = resolvedBaseUrl,
            contentsBase = contentsBase,
            spineHref = linearSpine[safeIndex].href.orEmpty()
        )
    }
    val allowedHost = remember(chapterUrl) { Uri.parse(chapterUrl).host }
    val latestAllowedHost by rememberUpdatedState(allowedHost)
    val latestLinearSpine by rememberUpdatedState(linearSpine)
    val latestSafeIndex by rememberUpdatedState(safeIndex)
    val latestOnSpineIndexChanged by rememberUpdatedState(onSpineIndexChanged)

    EpubChapterPane(
        spineIndex = safeIndex,
        spineCount = linearSpine.size,
        chapterUrl = chapterUrl,
        loadGeneration = manifestGeneration,
        textScale = textScale,
        layout = layout,
        navigation = navigation,
        onSpineIndexChanged = onSpineIndexChanged,
        modifier = modifier,
        createClient = { onPageFinished ->
            object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return false
                    if (uri.host != null && uri.host.equals(latestAllowedHost, ignoreCase = true)) {
                        // Internal chapter link (e.g. Index / TOC): sync spineIndex cleanly.
                        val targetPath = decodePathSafe(uri.path?.trimStart('/').orEmpty())
                        val matchedIdx = latestLinearSpine.indexOfFirst { item ->
                            val cleanHref = decodePathSafe(item.href?.trimStart('/').orEmpty())
                            cleanHref.isNotEmpty() && (targetPath == cleanHref || targetPath.endsWith("/$cleanHref"))
                        }
                        if (matchedIdx >= 0 && matchedIdx != latestSafeIndex) {
                            latestOnSpineIndexChanged(matchedIdx)
                            return true
                        }
                        val frag = uri.fragment
                        if (matchedIdx == latestSafeIndex && !frag.isNullOrBlank()) {
                            val escaped = frag.replace("\\", "\\\\").replace("'", "\\'")
                            view?.evaluateJavascript("window.__paper&&__paper.goToHash('$escaped')", null)
                            return true
                        }
                        return false
                    }
                    // Links leave the app only when the reader tapped one, and only for the web or
                    // mail: a book's own script can't send the phone to another app or scheme.
                    val scheme = uri.scheme?.lowercase()
                    if (request.hasGesture() && scheme in EXTERNAL_LINK_SCHEMES) {
                        runCatching {
                            val intent = Intent(Intent.ACTION_VIEW, uri)
                                .addCategory(Intent.CATEGORY_BROWSABLE)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(intent)
                        }
                    }
                    return true
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?
                ) {
                    if (request?.isForMainFrame == true && errorResponse?.statusCode == 403 && retry403Count < 2) {
                        retry403Count++
                        scope.launch { fetchFreshManifest() }
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (view != null) onPageFinished(view, url)
                }
            }
        }
    )
}

@Composable
private fun EpubErrorState(
    message: String,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
    title: String? = null,
    detail: String? = null
) {
    Box(
        modifier = modifier.fillMaxSize().background(PaperColors.ReadingPage).padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!title.isNullOrBlank()) {
                Text(
                    text = title,
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp,
                    color = PaperColors.Ink,
                    textAlign = TextAlign.Center
                )
            }
            Text(
                text = message,
                fontFamily = if (title != null) PaperFonts.UiSans else PaperFonts.Literary,
                fontSize = if (title != null) 13.sp else 14.sp,
                color = if (title != null) PaperColors.QuietText else PaperColors.Rust,
                textAlign = TextAlign.Center
            )
            if (!detail.isNullOrBlank() && detail != message) {
                Text(
                    text = detail,
                    fontFamily = PaperFonts.UiSans,
                    fontSize = 11.sp,
                    color = PaperColors.Rust,
                    textAlign = TextAlign.Center
                )
            }
            if (onRetry != null) {
                OutlinedButton(onClick = onRetry) {
                    Text("Retry", fontFamily = PaperFonts.Literary, color = PaperColors.Ink)
                }
            }
        }
    }
}

private fun guessMimeType(filename: String): String {
    val ext = filename.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "xhtml", "xht" -> "application/xhtml+xml"
        "html", "htm" -> "text/html"
        "css" -> "text/css"
        "js" -> "application/javascript"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        "ttf" -> "font/ttf"
        "otf" -> "font/otf"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }
}

/** Schemes a tapped link in a book may open in another app. */
private val EXTERNAL_LINK_SCHEMES = setOf("http", "https", "mailto")
