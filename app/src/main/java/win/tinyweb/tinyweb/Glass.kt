package win.tinyweb.tinyweb

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/**
 * The glass pass (William, Nov 20, 2026): the Android app
 * wears the same style as the iPhone - a soft gradient
 * under everything, and the bars and cards floating as
 * real blurred glass over it. One shared backdrop state:
 * the app's root draws the screens into it (hazeSource)
 * and every glass surface samples it.
 */
val LocalHazeState = compositionLocalOf<HazeState?> { null }

/** The iPhone app's backdrop: indigo into teal into clear, top-left to bottom-right. */
@Composable
fun appGradient(): Brush = Brush.linearGradient(
    colors = listOf(
        Color(0xFF3F51B5).copy(alpha = 0.25f),
        Color(0xFF009688).copy(alpha = 0.15f),
        Color.Transparent,
    ),
)

@Composable
fun glassStyle(): HazeStyle {
    val surface = MaterialTheme.colorScheme.surface
    return HazeStyle(
        backgroundColor = surface.copy(alpha = 0.30f),
        tint = HazeTint(surface.copy(alpha = 0.42f)),
        blurRadius = 24.dp,
        noiseFactor = 0.04f,
        fallbackTint = HazeTint(surface.copy(alpha = 0.88f)),
    )
}

/**
 * A surface of glass: blurred backdrop, a light edge, and
 * the shape's clip. On hardware without blur the fallback
 * tint keeps it readable - still translucent, never a
 * flat slab.
 */
@Composable
fun Modifier.glass(shape: Shape): Modifier {
    val state = LocalHazeState.current
    val styled = if (state != null) {
        hazeEffect(state = state, style = glassStyle()) {
            blurredEdgeTreatment = BlurredEdgeTreatment.Shape(shape)
        }
    } else {
        background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), shape)
    }
    return styled
        .border(1.dp, Color.White.copy(alpha = 0.30f), shape)
        .clip(shape)
}
