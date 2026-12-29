package win.tinyweb.tinyweb

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val AppTab.icon: ImageVector
    get() = when (this) {
        AppTab.CHATS -> Icons.AutoMirrored.Filled.Chat
        AppTab.PHOTOS -> Icons.Filled.PhotoLibrary
        AppTab.CALENDAR -> Icons.Filled.CalendarMonth
        AppTab.GAMES -> Icons.Filled.Tv
        AppTab.MORE -> Icons.Filled.MoreHoriz
    }

/**
 * The tabs along the bottom, [selected] lit, each with how much is new
 * or waiting there. Five names share the width, so they grow a little
 * with the text size and then stop, as in other apps.
 */
@Composable
internal fun TabBar(tabs: List<AppTab>, selected: AppTab, badge: (AppTab) -> Int, onPick: (AppTab) -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.2f))) {
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().navigationBarsPadding().selectableGroup()) {
                tabs.forEach { tab ->
                    TabItem(tab, tab == selected, badge(tab), Modifier.weight(1f)) { onPick(tab) }
                }
            }
        }
    }
}

@Composable
private fun TabItem(tab: AppTab, selected: Boolean, new: Int, modifier: Modifier, onClick: () -> Unit) {
    val color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier.selectable(selected, role = Role.Tab, onClick = onClick).defaultMinSize(minHeight = 64.dp).padding(vertical = 8.dp)
            .semantics { if (new > 0) contentDescription = "${tab.title}, $new" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            Icon(tab.icon, contentDescription = null, tint = color, modifier = Modifier.size(26.dp))
            if (new > 0) Text(
                if (new > 99) "99+" else "$new",
                color = MaterialTheme.colorScheme.onError, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.TopEnd).offset(x = 12.dp, y = (-4).dp)
                    .background(MaterialTheme.colorScheme.error, CircleShape).defaultMinSize(minWidth = 16.dp)
                    .padding(horizontal = 4.dp, vertical = 1.dp).clearAndSetSemantics { },
            )
        }
        Text(
            tab.title, color = color, fontSize = 12.sp, lineHeight = 14.sp, textAlign = TextAlign.Center,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}
