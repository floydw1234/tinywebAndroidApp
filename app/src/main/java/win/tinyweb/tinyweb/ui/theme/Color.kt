package win.tinyweb.tinyweb.ui.theme

import androidx.compose.ui.graphics.Color

// iOS system palette (mirrors the iPhone app: SwiftUI system colors +
// brand accent, no custom hex palette beyond these values).

/** Brand blue: iOS accent color and app-icon blue. */
val BrandBlue = Color(0xFF3686F2)

val BrandBlueLightContainer = Color(0xFFE3EEFD)
val BrandBlueDarkContainer = Color(0xFF1B3A5F)

// Light mode
val LightBackground = Color(0xFFFFFFFF)
val LightGroupedBackground = Color(0xFFF2F2F7)
val LightCard = Color(0xFFFFFFFF)
val LightElevated = Color(0xFFFFFFFF)
val LightPrimaryText = Color(0xFF000000)
val LightSecondaryText = Color(0x993C3C43) // #3C3C43 at 60%
val LightSeparator = Color(0x1F3C3C43) // #3C3C43 at 12%
val LightTheirBubble = Color(0xFFE9E9EB)
val LightError = Color(0xFFFF3B30)
val LightSuccess = Color(0xFF34C759)

// Dark mode
val DarkBackground = Color(0xFF000000)
val DarkGroupedBackground = Color(0xFF000000)
val DarkCard = Color(0xFF1C1C1E)
val DarkElevated = Color(0xFF2C2C2E)
val DarkPrimaryText = Color(0xFFFFFFFF)
val DarkSecondaryText = Color(0x99EBEBF5) // #EBEBF5 at 60%
val DarkSeparator = Color(0x5C545458) // #545458 at 36%
val DarkTheirBubble = Color(0xFF2C2C2E)
val DarkError = Color(0xFFFF453A)
val DarkSuccess = Color(0xFF30D158)

/** TV / player / call surfaces stay dark in both modes, as on iOS. */
val PlayerBackground = Color(0xFF000000)
val PlayerOnBackground = Color(0xFFFFFFFF)
