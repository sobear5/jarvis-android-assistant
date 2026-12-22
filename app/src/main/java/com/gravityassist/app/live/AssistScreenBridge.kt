package com.gravityassist.app.live

import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream

/**
 * In-memory bridge holding the OS screenshot captured by VoiceInteractionSession
 * when the user long-holds the power button, plus continuous live screen-share frames.
 */
object AssistScreenBridge {

    private val _initialScreenshot = MutableStateFlow<Bitmap?>(null)
    val initialScreenshot: StateFlow<Bitmap?> = _initialScreenshot.asStateFlow()

    private val _isLiveScreenSharing = MutableStateFlow(false)
    val isLiveScreenSharing: StateFlow<Boolean> = _isLiveScreenSharing.asStateFlow()

    @Volatile
    private var liveFrameListener: ((ByteArray) -> Unit)? = null

    val hasLiveFrameListener: Boolean get() = liveFrameListener != null

    fun setInitialScreenshot(bitmap: Bitmap?) {
        _initialScreenshot.value = bitmap
    }

    fun clearInitialScreenshot() {
        _initialScreenshot.value = null
    }

    fun setLiveScreenSharing(active: Boolean) {
        _isLiveScreenSharing.value = active
    }

    fun setLiveFrameListener(listener: ((ByteArray) -> Unit)?) {
        liveFrameListener = listener
    }

    fun dispatchLiveFrame(jpegBytes: ByteArray) {
        liveFrameListener?.invoke(jpegBytes)
    }

    fun encodeBitmapToJpeg(bitmap: Bitmap, maxDimension: Int = 1024, quality: Int = 72): ByteArray {
        val width = bitmap.width
        val height = bitmap.height
        val scale = if (maxOf(width, height) > maxDimension) {
            maxDimension.toFloat() / maxOf(width, height).toFloat()
        } else {
            1f
        }
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (width * scale).toInt().coerceAtLeast(1),
                (height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else {
            bitmap
        }

        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
        if (scaled !== bitmap) {
            scaled.recycle()
        }
        return out.toByteArray()
    }
}
