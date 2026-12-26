package win.tinyweb.tinyweb.ui.theme

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

/** Dialogs and sheets are drawn with these shapes, so their corners must
 *  stay the same size whatever the size of the box they round. */
class ThemeShapesTest {
    private fun cornerOf(shape: androidx.compose.ui.graphics.Shape, size: Size): Float {
        val outline = shape.createOutline(size, LayoutDirection.Ltr, Density(1f))
        return (outline as Outline.Rounded).roundRect.topLeftCornerRadius.x
    }

    @Test fun aDialogIsARoundedRectangleNotACircle() {
        val dialog = TinyWebShapes.extraLarge
        assertEquals(28f, cornerOf(dialog, Size(320f, 480f)), 0.01f)
        assertEquals(28f, cornerOf(dialog, Size(600f, 200f)), 0.01f)
    }

    @Test fun everyStepIsAFixedRadius() {
        with(TinyWebShapes) {
            for (shape in listOf(extraSmall, small, medium, large, extraLarge)) {
                assertEquals(cornerOf(shape, Size(320f, 480f)), cornerOf(shape, Size(900f, 900f)), 0.01f)
            }
        }
    }
}
