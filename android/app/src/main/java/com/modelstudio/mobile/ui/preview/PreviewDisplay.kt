package com.modelstudio.mobile.ui.preview

import android.app.Presentation
import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.webkit.WebView
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import com.modelstudio.mobile.uiText

internal enum class PreviewSize(val width: Int, val height: Int) {
    FIT(0, 0), PHONE(390, 844), DESKTOP(1280, 720);
    val label get() = if (this == FIT) uiText("Ekrana sığdır") else "$width × $height"
}

@Composable
internal fun DisplayPreview(size: PreviewSize, document: String, assets: PreviewAssets, failed: () -> Unit) {
    AndroidView(
        factory = { DisplaySurface(it, size, document, assets, failed) },
        modifier = Modifier.aspectRatio(size.width.toFloat() / size.height).testTag("preview-display"),
        update = {},
        onRelease = { it.release() },
    )
}

/** Only our HTML is presented. No MediaProjection, external activities or background capture. */
private class DisplaySurface(
    context: Context,
    private val size: PreviewSize,
    private val document: String,
    private val assets: PreviewAssets,
    private val failed: () -> Unit,
) : TextureView(context), TextureView.SurfaceTextureListener {
    private var surface: Surface? = null
    private var display: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var browser: WebView? = null
    init {
        surfaceTextureListener = this
        isClickable = true
        contentDescription = size.label
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        runCatching {
            texture.setDefaultBufferSize(size.width, size.height)
            val output = Surface(texture).also { surface = it }
            val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
            val manager = requireNotNull(context.getSystemService(DisplayManager::class.java))
            val vd = requireNotNull(manager.createVirtualDisplay("Model Studio", size.width, size.height, 160, output, flags))
            display = vd
            val window = Presentation(context, vd.display, android.R.style.Theme_Material_Light_NoActionBar_Fullscreen)
            presentation = window
            val view = WebView(window.context).apply { setupPreview(assets, failed) }
            browser = view
            window.setContentView(view)
            window.show()
            view.loadDataWithBaseURL("$ORIGIN/", document, "text/html", "UTF-8", null)
        }.onFailure { release(); failed() }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val target = browser ?: return false
        if (width <= 0 || height <= 0) return false
        if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
        val scaled = MotionEvent.obtain(event)
        try {
            scaled.transform(Matrix().apply { setScale(size.width.toFloat() / width, size.height.toFloat() / height) })
            target.dispatchTouchEvent(scaled)
        } finally { scaled.recycle() }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }
    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean { release(); return true }
    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit
    fun release() {
        runCatching { presentation?.dismiss() }
        presentation = null
        runCatching { browser?.stopLoading(); browser?.destroy() }
        browser = null
        display?.release()
        display = null
        surface?.release()
        surface = null
    }
}
