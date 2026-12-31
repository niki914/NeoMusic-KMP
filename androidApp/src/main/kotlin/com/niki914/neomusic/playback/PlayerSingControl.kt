package com.niki914.neomusic.playback

import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kyant.shapes.Capsule
import com.nevoit.material.clip.cornerMaskClip
import com.nevoit.material.core.component.Icon
import com.niki914.neomusic.R

@Composable
internal fun PlayerSingControl(
    present: Boolean,
    inputEnabled: Boolean,
    background: ColorProducer,
    tint: ColorProducer,
    modifier: Modifier = Modifier,
) {
    val visible = present
    val opacity = remember { Animatable(0f) }
    var retained by remember { mutableStateOf(false) }
    LaunchedEffect(visible) {
        if (visible) {
            retained = true
            opacity.animateTo(1f, tween(220))
        } else {
            opacity.animateTo(0f, tween(160))
            retained = false
        }
    }
    if (!retained) return

    val context = LocalContext.current
    Box(
        modifier = modifier
            .size(40.dp)
            .graphicsLayer { alpha = opacity.value * 0.45f }
            .cornerMaskClip(Capsule())
            .drawBehind { drawRect(background()) }
            .clickable(enabled = inputEnabled && visible, role = Role.Button) {
                Toast.makeText(context, "伴奏人声分离将在 P7 接入", Toast.LENGTH_SHORT).show()
            }
            .semantics { contentDescription = "伴奏人声分离将在 P7 接入" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.sing_sparkle),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(28.dp),
        )
    }
}
