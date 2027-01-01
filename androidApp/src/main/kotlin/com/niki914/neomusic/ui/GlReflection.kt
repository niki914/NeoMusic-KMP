package com.niki914.neomusic.ui

import android.content.Context
import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.opengl.GLUtils
import android.util.Log // githooks:ignore log-api
import kotlinx.coroutines.suspendCancellableCoroutine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.roundToInt

internal object GlReflection {

    private const val Tag = "GlReflection"

    const val Enabled = true

    private const val ShaderVersion = "ramp2.0"

    internal const val VideoRadiusPx = 60f

    internal const val MaxLodTrim = 1

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "reflection-gl").apply { isDaemon = true }
    }

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var mirrorProgram = 0
    private var downProgram = 0
    private var compositeProgram = 0

    private var levels = 0
    @Volatile private var broken = false

    private var logged = false
    private val uniforms = HashMap<String, Int>()

    private val quad: FloatBuffer = ByteBuffer
        .allocateDirect(4 * 2 * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            position(0)
        }

    suspend fun render(
        context: Context,
        input: Bitmap,
        riseRatio: Float,
        bleedRatio: Float,
    ): Bitmap? {
        if (!Enabled || broken || input.config == Bitmap.Config.HARDWARE) return null
        return suspendCancellableCoroutine { continuation ->
            executor.execute {
                val result = runCatching { draw(context, input, riseRatio, bleedRatio) } // githooks:ignore uncancellable-run-catching
                    .getOrElse { error ->
                        Log.w(Tag, "GPU 倒影失败，回落 CPU", error) // githooks:ignore log-api
                        null
                    }
                if (continuation.isActive) continuation.resume(result)
            }
        }
    }

    private fun draw(
        context: Context,
        input: Bitmap,
        riseRatio: Float,
        bleedRatio: Float,
    ): Bitmap? {

        if (input.width != input.height) return null

        ensureContext(context)

        val width = input.width
        val geometry = ReflectionGeometry(width, riseRatio, bleedRatio)
        val height = geometry.height

        val source = IntArray(1)
        val pyramid = IntArray(levels + 1)
        val pyramidFramebuffers = IntArray(levels + 1)
        val target = IntArray(1)
        val targetFramebuffer = IntArray(1)
        try {
            GLES30.glGenTextures(1, source, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, source[0])
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, input, 0)
            configureTexture()

            for (level in 0..levels) {
                val levelWidth = (width shr level).coerceAtLeast(1)
                val levelHeight = (height shr level).coerceAtLeast(1)
                GLES30.glGenTextures(1, pyramid, level)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, pyramid[level])

                GLES30.glTexStorage2D(
                    GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, levelWidth, levelHeight
                )
                configureTexture()

                GLES30.glGenFramebuffers(1, pyramidFramebuffers, level)
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, pyramidFramebuffers[level])
                GLES30.glFramebufferTexture2D(
                    GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D,
                    pyramid[level], 0
                )
                check(
                    GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) ==
                            GLES30.GL_FRAMEBUFFER_COMPLETE
                ) { "第 $level 层 FBO 不完整" }
            }

            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glDisable(GLES30.GL_SCISSOR_TEST)

            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, pyramidFramebuffers[0])
            GLES30.glViewport(0, 0, width, height)
            GLES30.glUseProgram(mirrorProgram)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, source[0])
            GLES30.glUniform1i(location(mirrorProgram, "uTexSampler"), 0)
            GLES30.glUniform1f(location(mirrorProgram, "uSide"), width.toFloat())
            GLES30.glUniform1f(location(mirrorProgram, "uHeight"), height.toFloat())
            GLES30.glUniform1f(location(mirrorProgram, "uRise"), geometry.rise.toFloat())
            GLES30.glUniform1f(
                location(mirrorProgram, "uStripFraction"),
                geometry.strip.toFloat() / width,
            )

            GLES30.glUniform4f(location(mirrorProgram, "uCrop"), 0f, 0f, 1f, 1f)
            drawQuad()

            for (level in 1..levels) {
                val parentWidth = (width shr (level - 1)).coerceAtLeast(1)
                val parentHeight = (height shr (level - 1)).coerceAtLeast(1)
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, pyramidFramebuffers[level])
                GLES30.glViewport(
                    0, 0,
                    (width shr level).coerceAtLeast(1),
                    (height shr level).coerceAtLeast(1),
                )
                GLES30.glUseProgram(downProgram)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, pyramid[level - 1])
                GLES30.glUniform1i(location(downProgram, "uTexSampler"), 0)
                GLES30.glUniform2f(
                    location(downProgram, "uParentSize"),
                    parentWidth.toFloat(),
                    parentHeight.toFloat(),
                )
                drawQuad()
            }

            GLES30.glGenTextures(1, target, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, target[0])
            GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, width, height)
            configureTexture()

            GLES30.glGenFramebuffers(1, targetFramebuffer, 0)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, targetFramebuffer[0])
            GLES30.glFramebufferTexture2D(
                GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D,
                target[0], 0
            )
            check(
                GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) ==
                        GLES30.GL_FRAMEBUFFER_COMPLETE
            ) { "输出 FBO 不完整" }

            GLES30.glViewport(0, 0, width, height)
            GLES30.glUseProgram(compositeProgram)
            for (level in 0..levels) {
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + level)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, pyramid[level])
                GLES30.glUniform1i(location(compositeProgram, "level$level"), level)
            }
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glUniform2f(
                location(compositeProgram, "uImageSize"), width.toFloat(), height.toFloat()
            )
            GLES30.glUniform1f(location(compositeProgram, "uRadius"), VideoRadiusPx)
            val maxLod = (levels - MaxLodTrim).coerceAtLeast(1)
            GLES30.glUniform1f(location(compositeProgram, "uMaxLevel"), maxLod.toFloat())

            GLES30.glUniform1f(
                location(compositeProgram, "uBlurStart"), geometry.blurStart.toFloat()
            )
            GLES30.glUniform1f(
                location(compositeProgram, "uBlurHeight"), geometry.blurHeight.toFloat()
            )
            drawQuad()

            val pixels = ByteBuffer
                .allocateDirect(width * height * 4)
                .order(ByteOrder.nativeOrder())
            GLES30.glReadPixels(
                0, 0, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels
            )
            pixels.position(0)
            val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            output.copyPixelsFromBuffer(pixels)
            if (!logged) {
                logged = true
                Log.i( // githooks:ignore log-api
                    Tag,
                    "GPU 倒影生效 $ShaderVersion ${width}x$height, 金字塔 ${levels + 1} 级, " +
                            "最高采样 L$maxLod, radius=${VideoRadiusPx * 1.6}px"
                )
            }
            return output
        } finally {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            if (targetFramebuffer[0] != 0) GLES30.glDeleteFramebuffers(1, targetFramebuffer, 0)
            if (target[0] != 0) GLES30.glDeleteTextures(1, target, 0)
            for (level in 0..levels) {
                if (pyramidFramebuffers[level] != 0) {
                    GLES30.glDeleteFramebuffers(1, pyramidFramebuffers, level)
                }
                if (pyramid[level] != 0) GLES30.glDeleteTextures(1, pyramid, level)
            }
            if (source[0] != 0) GLES30.glDeleteTextures(1, source, 0)
        }
    }

    private fun configureTexture() {
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE
        )
    }

    private fun drawQuad() {
        quad.position(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, quad)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun location(program: Int, name: String): Int = uniforms.getOrPut("$program:$name") {
        GLES30.glGetUniformLocation(program, name).also {
            if (it < 0) Log.w(Tag, "uniform $name 没被 shader 使用，跳过") // githooks:ignore log-api
        }
    }

    private fun ensureContext(context: Context) {
        if (display !== EGL14.EGL_NO_DISPLAY) return
        try {
            val newDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            check(newDisplay !== EGL14.EGL_NO_DISPLAY) { "eglGetDisplay 失败" }
            check(EGL14.eglInitialize(newDisplay, IntArray(2), 0, IntArray(2), 1)) {
                "eglInitialize 失败: 0x${EGL14.eglGetError().toString(16)}"
            }

            val config = chooseConfig(newDisplay)
            val newContext = EGL14.eglCreateContext(
                newDisplay,
                config,
                EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE),
                0,
            )
            check(newContext !== EGL14.EGL_NO_CONTEXT) { "eglCreateContext 失败" }

            val newSurface = EGL14.eglCreatePbufferSurface(
                newDisplay,
                config,
                intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE),
                0,
            )
            check(newSurface !== EGL14.EGL_NO_SURFACE) { "eglCreatePbufferSurface 失败" }
            check(EGL14.eglMakeCurrent(newDisplay, newSurface, newSurface, newContext)) {
                "eglMakeCurrent 失败"
            }

            val textureUnits = IntArray(1)
            GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_IMAGE_UNITS, textureUnits, 0)
            levels = ceil(log2(max(1f, 1.6f * VideoRadiusPx))).toInt()
                .coerceAtMost(minOf(10, textureUnits[0] - 1))

            mirrorProgram = buildProgram(
                context,
                "shaders/reflection_flip.vert",
                readAsset(context, "shaders/reflection_mirror.frag"),
                "reflection_mirror.frag",
            )
            downProgram = buildProgram(
                context,
                "shaders/reflection_plain.vert",
                readAsset(context, "shaders/artist_lpf_down.frag"),
                "artist_lpf_down.frag",
            )
            compositeProgram = buildProgram(
                context,
                "shaders/reflection_plain.vert",
                compositeSource(context),
                "reflection_composite.frag",
            )
            display = newDisplay
            eglContext = newContext
            eglSurface = newSurface
        } catch (error: Throwable) { // githooks:ignore bare-catch
            broken = true
            Log.w(Tag, "建 GL 上下文失败", error) // githooks:ignore log-api
            throw error
        }
    }

    private fun compositeSource(context: Context): String = buildString {
        append("precision highp float;\nvarying vec2 vTexCoord;\n")
        for (level in 0..levels) append("uniform sampler2D level$level;\n")
        append("vec4 atLevel(vec2 p, int level) {\n")
        for (level in 0 until levels) {
            append("if (level == $level) return texture2D(level$level, p);\n")
        }
        append("return texture2D(level$levels, p);\n}\n")
        append(readAsset(context, "shaders/reflection_composite.frag"))
    }

    private fun chooseConfig(display: EGLDisplay): EGLConfig {
        val attributes = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0)) {
            "eglChooseConfig 失败"
        }
        check(count[0] > 0) { "没有可用的 GLES3 EGLConfig" }
        return checkNotNull(configs[0])
    }

    private fun buildProgram(
        context: Context,
        vertexAsset: String,
        fragmentSource: String,
        fragmentName: String,
    ): Int {
        val vertex = compile(
            GLES30.GL_VERTEX_SHADER, readAsset(context, vertexAsset), vertexAsset
        )
        val fragment = compile(GLES30.GL_FRAGMENT_SHADER, fragmentSource, fragmentName)
        val id = GLES30.glCreateProgram()
        GLES30.glAttachShader(id, vertex)
        GLES30.glAttachShader(id, fragment)
        GLES30.glBindAttribLocation(id, 0, "aFramePosition")
        GLES30.glLinkProgram(id)
        val status = IntArray(1)
        GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, status, 0)
        val log = GLES30.glGetProgramInfoLog(id)
        GLES30.glDeleteShader(vertex)
        GLES30.glDeleteShader(fragment)
        check(status[0] == GLES30.GL_TRUE) { "program $fragmentName 链接失败: $log" }
        return id
    }

    private fun readAsset(context: Context, name: String): String =
        context.assets.open(name).bufferedReader().use { it.readText() }

    private fun compile(type: Int, source: String, name: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        check(status[0] == GLES30.GL_TRUE) {
            "shader $name 编译失败: ${GLES30.glGetShaderInfoLog(shader)}"
        }
        return shader
    }
}

internal class ReflectionGeometry(
    val side: Int,
    riseRatio: Float,
    bleedRatio: Float = 0.5f,
    val sourceHeight: Int = side,
    outputHeight: Int? = null,
    blurStartFraction: Float? = null,
    reflectionSourceFraction: Float? = null,
    blurEndFraction: Float? = null,
    blurCircleBottomFraction: Float? = null,
    blurHorizontalScale: Float = 1f,
) {
    val height = outputHeight ?: (side + (side * riseRatio).roundToInt().coerceAtLeast(1))
    val rise = (height - sourceHeight).coerceAtLeast(0)
    val strip = (reflectionSourceFraction?.let { sourceHeight * it } ?: (side * riseRatio / 3f))
        .roundToInt().coerceIn(1, sourceHeight)
    private val blurReference = sourceHeight * (blurCircleBottomFraction ?: 1f)
    val bleed = if (blurStartFraction != null) (sourceHeight - blurReference * blurStartFraction).roundToInt()
        .coerceAtMost(sourceHeight) else (rise * bleedRatio).roundToInt().coerceIn(0, rise)

    val blurStart = sourceHeight - bleed

    val blurEnd = blurEndFraction?.let { (blurReference * it).roundToInt() } ?: height

    private val maxBlurDistance = if (blurCircleBottomFraction != null)
        hypot(side / (2f * blurHorizontalScale), height.toFloat()) else height.toFloat()
    val blurHeight = if (blurStart >= maxBlurDistance) 0 else (blurEnd - blurStart).coerceAtLeast(0)
}
