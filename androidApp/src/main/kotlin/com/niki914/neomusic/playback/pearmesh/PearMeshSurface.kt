package com.niki914.neomusic.playback.pearmesh

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.niki914.neomusic.playback.pearmesh.gl.EglRenderThread
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@Composable
fun PearMeshSurface(
    state: PearMeshState,
    modifier: Modifier = Modifier,
    artwork: Bitmap? = null,
    onFrameReady: (Boolean) -> Unit = {},
    renderingEnabled: Boolean = true,
    minActiveState: Lifecycle.State = Lifecycle.State.RESUMED,
    onFramePresented: (Boolean) -> Unit = {},
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestFrameReady = rememberUpdatedState(onFrameReady)
    val latestFramePresented = rememberUpdatedState(onFramePresented)
    val latestRenderingEnabled = rememberUpdatedState(renderingEnabled)
    key(state) {
        val canRender = remember { AtomicBoolean(false) }
        val view = remember { AtomicReference<PearMeshTextureView?>(null) }
        DisposableEffect(lifecycleOwner, view, minActiveState) {
            val lifecycle = lifecycleOwner.lifecycle
            fun updateRenderingState() {
                val enabled = latestRenderingEnabled.value && lifecycle.currentState.isAtLeast(minActiveState)
                canRender.set(enabled)
                view.get()?.setRenderingEnabled(enabled)
            }

            val observer = LifecycleEventObserver { _, _ -> updateRenderingState() }
            lifecycle.addObserver(observer)
            updateRenderingState()

            onDispose {
                lifecycle.removeObserver(observer)
                canRender.set(false)
                view.get()?.setRenderingEnabled(false)
            }
        }
        SideEffect {
            val enabled = renderingEnabled && lifecycleOwner.lifecycle.currentState.isAtLeast(minActiveState)
            canRender.set(enabled)
            view.get()?.setRenderingEnabled(enabled)
        }

        AndroidView(
            factory = { context ->
                PearMeshTextureView(context, state) { ready ->
                    latestFramePresented.value(ready && view.get()?.hasPresentedFrame == true)
                    latestFrameReady.value(ready)
                }.apply {
                    setArtwork(artwork)
                    setRenderingEnabled(canRender.get())
                    view.set(this)
                }
            },
            modifier = modifier,
            onRelease = {
                view.compareAndSet(it, null)
                it.release()
            },
            update = { it.setArtwork(artwork) },
        )
    }
}

internal class PearMeshTextureView(
    context: Context,
    private val state: PearMeshState,
    private val onFrameReady: (Boolean) -> Unit,
) : TextureView(context), TextureView.SurfaceTextureListener {
    private var renderThread: EglRenderThread? = null
    private var renderSurface: Surface? = null
    private var artwork: Bitmap? = null
    private var renderingEnabled = false
    private var frameReady = false
    private var released = false
    var hasPresentedFrame = false
        private set

    init {
        isOpaque = true
        surfaceTextureListener = this
    }

    fun setArtwork(bitmap: Bitmap?) {
        if (bitmap == null || artwork === bitmap) return
        artwork = bitmap

        state.setArtwork(bitmap)
    }

    fun setRenderingEnabled(enabled: Boolean) {
        renderingEnabled = enabled
        renderThread?.setRenderingEnabled(enabled)
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        if (released) return
        stopRenderer()
        frameReady = false
        hasPresentedFrame = false
        alpha = 1f
        onFrameReady(false)
        val surface = Surface(texture)
        renderSurface = surface
        renderThread = EglRenderThread(
            context = context.applicationContext,
            surface = surface,
            initialWidth = width,
            initialHeight = height,
            stateProvider = state::snapshot,
            initiallyRenderingEnabled = renderingEnabled,
            statsListener = state::setRenderDebugInfo,
            frameCaptureRequest = state.frameCaptureRequest,
            onRenderError = {
                post {
                    if (!released && renderSurface === surface) {

                        alpha = 0f
                        frameReady = true
                        hasPresentedFrame = false
                        onFrameReady(true)
                    }
                }
            },
        ).also { it.start() }
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
        renderThread?.resize(width, height)
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
        if (!released && !frameReady) {

            frameReady = true
            val surface = renderSurface

            post {
                if (!released && frameReady && renderSurface === surface) {
                    hasPresentedFrame = alpha == 1f
                    onFrameReady(true)
                }
            }
        }
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        val renderer = renderThread
        renderThread = null
        renderSurface = null

        renderer?.stop { texture.release() }
        frameReady = false
        hasPresentedFrame = false
        onFrameReady(false)
        return renderer == null
    }

    fun release() {
        released = true
        renderThread?.stop()
    }

    private fun stopRenderer() {
        renderThread?.stop()
        renderThread = null
        renderSurface = null
    }
}
