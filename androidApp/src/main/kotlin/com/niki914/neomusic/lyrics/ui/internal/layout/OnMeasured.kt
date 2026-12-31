package com.niki914.neomusic.lyrics.ui.internal.layout

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout

internal fun Modifier.onMeasured(ready: (() -> Unit)?): Modifier =
    if (ready == null) this
    else
        layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            ready()
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
