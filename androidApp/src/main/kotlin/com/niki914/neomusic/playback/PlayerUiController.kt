package com.niki914.neomusic.playback

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nevoit.material.theme.tokens.Springs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch


private const val SettleVelocity = 1.5f


class PlayerUiController {


    var motionArtworkEnabled: Boolean by mutableStateOf(true)

    private val anim = Animatable(0f)


    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)


    val progress: Float get() = anim.value


    var present: Boolean by mutableStateOf(false)
        private set

    var isClosing: Boolean by mutableStateOf(false)
        private set

    var isDragging: Boolean by mutableStateOf(false)
        private set


    internal var isExpanded: Boolean by mutableStateOf(false)
        private set

    val acceptsInput: Boolean get() = present && !isClosing


    var animationRequest: Int by mutableIntStateOf(0)
        private set

    private var target = 0f
    private var velocity = 0f

    fun open() = request(open = true, velocity = null)

    fun close() = request(open = false, velocity = null)


    fun onDrag(deltaProgress: Float) {
        isExpanded = false
        if (!present) present = true
        isClosing = false
        isDragging = true
        val next = (anim.value + deltaProgress).coerceIn(0f, 1f)
        scope.launch { anim.snapTo(next) }
    }


    fun onDragEnd(velocityProgress: Float) {
        val open = when {
            velocityProgress > SettleVelocity -> true
            velocityProgress < -SettleVelocity -> false
            else -> anim.value > 0.5f
        }
        request(open, velocityProgress)
    }


    fun animationTarget(): Pair<Float, Float> = target to velocity


    fun onAnimationSettled() {
        isExpanded = target > 0f
        if (target <= 0f) present = false
    }


    suspend fun animate() {
        anim.animateTo(
            targetValue = target,
            animationSpec = if (target > 0.5f) OpenSpec else CloseSpec,
            initialVelocity = velocity,
        )
    }

    private fun request(open: Boolean, velocity: Float?) {
        if (!open) isExpanded = false
        present = true
        isClosing = !open
        isDragging = false
        target = if (open) 1f else 0f


        this.velocity = velocity ?: anim.velocity
        animationRequest++
    }

    private companion object {
        val OpenSpec =
            Springs.smooth(durationMillis = 325, visibilityThreshold = 0.0001f, extraBounce = -0.1)
        val CloseSpec = Springs.smooth(durationMillis = 350, visibilityThreshold = 0.0001f)
    }
}
