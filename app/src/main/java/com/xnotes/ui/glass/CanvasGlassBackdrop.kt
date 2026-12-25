package com.xnotes.ui.glass

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.xnotes.gl.InfiniteCanvasView
import com.xnotes.ui.InfiniteEditor
import java.util.concurrent.atomic.AtomicBoolean

private const val BACKDROP_SCALE_DIVISOR = 4
private const val BACKDROP_MAX_EDGE = 720
private const val INTERACTIVE_INTERVAL_MS = 48L
private const val SETTLED_DELAY_MS = 24L
private const val RETRY_DELAY_MS = 80L
private const val MAX_RETRIES = 6
private const val RING_SIZE = 3

/** Downscaled PixelCopy target dimensions for a canvas view: blurred by glass, so 1/4-res is sharp and cheap. */
internal fun glassBackdropSize(viewW: Int, viewH: Int): Pair<Int, Int> {
    if (viewW <= 0 || viewH <= 0) return 0 to 0
    val w = ((viewW + BACKDROP_SCALE_DIVISOR - 1) / BACKDROP_SCALE_DIVISOR).coerceIn(1, viewW)
    val h = ((viewH + BACKDROP_SCALE_DIVISOR - 1) / BACKDROP_SCALE_DIVISOR).coerceIn(1, viewH)
    val maxSide = maxOf(w, h)
    return if (maxSide > BACKDROP_MAX_EDGE) {
        val scale = BACKDROP_MAX_EDGE.toDouble() / maxSide
        maxOf(1, (w * scale).toInt()) to maxOf(1, (h * scale).toInt())
    } else {
        w to h
    }
}

private class CanvasBackdropCapturer(
    private val view: InfiniteCanvasView,
    private val backdrop: GlassBackdrop,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val postScheduled = AtomicBoolean(false)
    private val ring = arrayOfNulls<Bitmap>(RING_SIZE)
    private var ringIndex = 0
    private var inFlight = false
    private var dirty = false
    private var disposed = false
    private var lastCaptureMs = 0L
    private var retryCount = 0

    var image by mutableStateOf<ImageBitmap?>(null)
        private set

    private val captureRunnable = Runnable { performCapture() }
    private val scheduleRunnable = Runnable {
        postScheduled.set(false)
        scheduleOnMain()
    }

    /** Zero-allocation hook invoked on the GL thread after each drawn frame. */
    val frameHook: () -> Unit = {
        if (!disposed && postScheduled.compareAndSet(false, true)) {
            mainHandler.post(scheduleRunnable)
        }
    }

    fun requestInitial() {
        if (disposed) return
        retryCount = 0
        mainHandler.post(scheduleRunnable)
    }

    fun onDocumentChanged() {
        if (disposed) return
        image = null
        retryCount = 0
        backdrop.moved++
        dirty = true
        scheduleOnMain()
    }

    private fun scheduleOnMain() {
        if (disposed) return
        if (inFlight) {
            dirty = true
            return
        }
        mainHandler.removeCallbacks(captureRunnable)
        val now = SystemClock.uptimeMillis()
        val delay = if (view.isInteractive) {
            val elapsed = now - lastCaptureMs
            (INTERACTIVE_INTERVAL_MS - elapsed).coerceAtLeast(0L)
        } else {
            SETTLED_DELAY_MS
        }
        mainHandler.postDelayed(captureRunnable, delay)
    }

    private fun scheduleRetry() {
        if (disposed || retryCount >= MAX_RETRIES) return
        retryCount++
        mainHandler.removeCallbacks(captureRunnable)
        mainHandler.postDelayed(captureRunnable, RETRY_DELAY_MS)
    }

    private fun nextBitmap(w: Int, h: Int): Bitmap? {
        val idx = ringIndex
        ringIndex = (ringIndex + 1) % RING_SIZE
        val existing = ring[idx]
        if (existing != null && !existing.isRecycled && existing.width == w && existing.height == h) {
            return existing
        }
        val fresh = try {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            return null
        }
        ring[idx] = fresh
        return fresh
    }

    private fun performCapture() {
        if (disposed || inFlight) return
        if (!view.isAttachedToWindow || view.width <= 0 || view.height <= 0 || view.holder.surface?.isValid != true) {
            scheduleRetry()
            return
        }
        val (bw, bh) = glassBackdropSize(view.width, view.height)
        if (bw <= 0 || bh <= 0) {
            scheduleRetry()
            return
        }
        val target = nextBitmap(bw, bh) ?: return
        inFlight = true
        dirty = false
        lastCaptureMs = SystemClock.uptimeMillis()
        val started = runCatching {
            PixelCopy.request(view, target, { result ->
                inFlight = false
                if (disposed) return@request
                if (result == PixelCopy.SUCCESS) {
                    retryCount = 0
                    image = target.asImageBitmap()
                    backdrop.moved++
                } else {
                    scheduleRetry()
                }
                if (dirty) {
                    dirty = false
                    scheduleOnMain()
                }
            }, mainHandler)
        }.isSuccess
        if (!started) {
            inFlight = false
            scheduleRetry()
        }
    }

    fun dispose() {
        disposed = true
        mainHandler.removeCallbacks(scheduleRunnable)
        mainHandler.removeCallbacks(captureRunnable)
    }
}

/**
 * Captures periodic downscaled snapshots of the OpenGL [InfiniteEditor] surface into [backdrop]
 * while [enabled] is true, returning the latest [ImageBitmap] for [Modifier.glassBitmapSource].
 */
@Composable
internal fun rememberCanvasGlassBackdrop(
    canvas: InfiniteEditor,
    backdrop: GlassBackdrop,
    enabled: Boolean,
): ImageBitmap? {
    if (!enabled) return null
    val capturer = remember(canvas, backdrop) { CanvasBackdropCapturer(canvas.view, backdrop) }
    DisposableEffect(capturer) {
        canvas.view.onFrameDrawn = capturer.frameHook
        capturer.requestInitial()
        onDispose {
            if (canvas.view.onFrameDrawn === capturer.frameHook) {
                canvas.view.onFrameDrawn = null
            }
            capturer.dispose()
        }
    }
    LaunchedEffect(capturer, canvas.documentRevision) {
        capturer.onDocumentChanged()
    }
    return capturer.image
}
