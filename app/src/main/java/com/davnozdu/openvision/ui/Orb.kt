package com.davnozdu.openvision.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.davnozdu.openvision.Stage
import kotlinx.coroutines.delay
import kotlin.math.sin

/** OpenVision's orb: nine woven rings of light. It shrinks and brightens when listening, flutters when thinking, breathes widely when speaking. */
@Composable
fun Orb(stage: Stage, modifier: Modifier) {
    val slow by eased(when (stage) { Stage.LISTENING -> .006f; Stage.THINKING, Stage.LOADING -> .014f; Stage.SPEAKING -> .06f; Stage.OFF -> 0f; else -> .02f })
    val fast by eased(when (stage) { Stage.THINKING, Stage.LOADING -> .03f; Stage.SPEAKING -> .01f; else -> 0f })
    val size by eased(when (stage) { Stage.LISTENING -> .9f; Stage.THINKING, Stage.LOADING -> .98f; Stage.SPEAKING -> 1.06f; else -> 1f })
    val glow by eased(when (stage) { Stage.OFF -> .12f; Stage.LISTENING -> .62f; Stage.THINKING, Stage.LOADING -> .5f; Stage.SPEAKING -> .8f; else -> .34f })
    val light by eased(if (stage == Stage.OFF) .4f else 1f)
    var time by remember { mutableFloatStateOf(0f) }
    val calm = stage == Stage.WAITING
    val life = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(stage == Stage.OFF, calm) {
        // Still while switched off, and for those who turned animations off in Android.
        if (stage == Stage.OFF || !ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        // Only while somebody can see it.
        life.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val begin = withFrameNanos { it } - (time * 1e9f).toLong()
            while (true) {
                withFrameNanos { time = (it - begin) / 1e9f }
                // So slow a turn looks the same at a quarter of the frames.
                if (calm) delay(CALM_MS)
            }
        }
    }
    Canvas(modifier) {
        val radius = this.size.minDimension / 2 * size * (1 + sin(time * 1.2f) * slow + sin(time * 3.3f) * fast)
        drawCircle(Brush.radialGradient(0f to Palette.Accent.copy(alpha = glow * .55f), .55f to Palette.Accent.copy(alpha = glow * .28f), 1f to Color.Transparent,
            radius = this.size.minDimension / 2), this.size.minDimension / 2)
        val spin = time * 3.4f
        rings(radius, spin, 9f, light * .16f)
        rings(radius, spin, 2.6f, light)
    }
}

private const val CALM_MS = 28L

@Composable private fun eased(target: Float) = animateFloatAsState(target, tween(500), label = "orb")

private fun DrawScope.rings(radius: Float, spin: Float, width: Float, alpha: Float) {
    val w = radius * 1.56f
    val h = radius * .9f
    val at = Offset(center.x - w / 2, center.y - h / 2)
    val light = Brush.linearGradient(listOf(Palette.Bright, Palette.Accent, Palette.Deep.copy(alpha = .55f)), at, Offset(at.x + w, at.y))
    for (i in 0 until 9) rotate(i * 40f + spin) { drawOval(light, at, Size(w, h), alpha, Stroke(width * density / 1.5f)) }
}
