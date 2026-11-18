package win.tinyweb.tinyweb

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test
import win.tinyweb.tinyweb.ui.theme.BrandBlue
import win.tinyweb.tinyweb.ui.theme.DarkCard
import win.tinyweb.tinyweb.ui.theme.DarkError
import win.tinyweb.tinyweb.ui.theme.DarkSuccess
import win.tinyweb.tinyweb.ui.theme.DarkTheirBubble
import win.tinyweb.tinyweb.ui.theme.LightError
import win.tinyweb.tinyweb.ui.theme.LightGroupedBackground
import win.tinyweb.tinyweb.ui.theme.LightSuccess
import win.tinyweb.tinyweb.ui.theme.LightTheirBubble

class ThemePaletteTest {
    @Test
    fun paletteMatchesIosValues() {
        assertEquals(Color(0xFF3686F2), BrandBlue)
        assertEquals(Color(0xFFF2F2F7), LightGroupedBackground)
        assertEquals(Color(0xFFE9E9EB), LightTheirBubble)
        assertEquals(Color(0xFF1C1C1E), DarkCard)
        assertEquals(Color(0xFF2C2C2E), DarkTheirBubble)
        assertEquals(Color(0xFFFF3B30), LightError)
        assertEquals(Color(0xFFFF453A), DarkError)
        assertEquals(Color(0xFF34C759), LightSuccess)
        assertEquals(Color(0xFF30D158), DarkSuccess)
    }
}
