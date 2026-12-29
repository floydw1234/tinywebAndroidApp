package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun fmtTime(ts: Long): String = SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(ts * 1000))
internal fun fmtEvent(ts: Long): String = SimpleDateFormat("EEE d MMM HH:mm", Locale.getDefault()).format(Date(ts * 1000))

/**
 * Button content that is never words alone: an icon,
 * then the words (William, Nov 20, 2026 — he does not
 * like buttons that just have text).
 */
@Composable
internal fun IconText(icon: ImageVector, label: String) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(6.dp))
    Text(label)
}

/** A primary action as a glass pill: icon first, words second. */
@Composable
internal fun IconPillButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier.glass(RoundedCornerShape(24.dp)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * A round icon control with its name underneath — the
 * call-screen and TV-remote pattern, like the iPhone's.
 */
@Composable
internal fun LabeledIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        FilledIconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.size(52.dp),
            colors = androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(
                containerColor = containerColor,
                contentColor = contentColor,
                disabledContainerColor = containerColor.copy(alpha = 0.4f),
                disabledContentColor = contentColor.copy(alpha = 0.4f),
            ),
        ) { Icon(icon, contentDescription = label, modifier = Modifier.size(26.dp)) }
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

/**
 * Screen top: a back arrow and the screen's name, on as many lines as it
 * needs, then its [actions]. At large text the name goes under the arrow,
 * where a long word fits.
 */
@Composable
internal fun BackTitleRow(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    val under = isLargeText() && title.isNotEmpty()
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            if (under) Spacer(Modifier.weight(1f)) else Text(title, style = screenTitle(), modifier = Modifier.weight(1f))
            actions()
        }
        if (under) Text(title, style = screenTitle())
    }
}

/** The top of a tab's first screen: its name, with nowhere to go back to. */
@Composable
internal fun TabTitleRow(title: String, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = screenTitle(), modifier = Modifier.weight(1f))
        actions()
    }
}

/** True when the text is so large that things beside one another have to go under one another. */
@Composable
internal fun isLargeText(): Boolean = LocalDensity.current.fontScale >= 1.5f

/** The largest words on a screen. They are big already, so they stop growing before one long word needs two lines. */
@Composable
internal fun screenTitle(): TextStyle {
    val style = MaterialTheme.typography.titleLarge
    val smaller = 1.4f / LocalDensity.current.fontScale
    return if (smaller < 1f) style.copy(fontSize = style.fontSize * smaller, lineHeight = style.lineHeight * smaller) else style
}

/** A size for text inside a picture of a fixed size, which can't grow with the rest. */
@Composable
internal fun fixedTextSize(size: Dp): TextUnit = with(LocalDensity.current) { size.toSp() }

/** How many new messages or things: a filled number that grows with the text, and nothing for none. */
@Composable
internal fun CountBadge(count: Int) {
    if (count <= 0) return
    Text(
        if (count > 99) "99+" else "$count",
        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier.background(MaterialTheme.colorScheme.primary, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp)
            .semantics { contentDescription = "$count new" },
    )
}

/** A card in glass, matching the iPhone's cards. */
@Composable
internal fun GlassRoomCard(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.glass(RoundedCornerShape(24.dp)).clickable(onClick = onClick).padding(14.dp), content = content)
}

/**
 * One full-width row that opens a screen: icon, name, a word on it when
 * the name doesn't say enough, how much is new there ([new]), and a dot
 * when something in it needs you ([needsYou] says what).
 */
@Composable
internal fun RoomRow(
    icon: ImageVector, title: String, subtitle: String? = null, needsYou: String? = null, new: Int = 0, onClick: () -> Unit,
) {
    GlassRoomCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(28.dp))
            Column(Modifier.weight(1f)) { TitleWithDot(title, needsYou); subtitle?.let { Text(it) } }
            CountBadge(new)
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * The dot that says something still needs you, on the way to it and on
 * the thing itself. [description] says what, for TalkBack. Whether it
 * shows is [Attention]'s to say, never the screen's.
 */
@Composable
internal fun AttentionDot(description: String, modifier: Modifier = Modifier) {
    Box(
        modifier.size(10.dp).background(MaterialTheme.colorScheme.primary, CircleShape)
            .semantics { contentDescription = description },
    )
}

/** A bold title with the [AttentionDot] after it while [needsYou] (what needs you) is set. */
@Composable
internal fun TitleWithDot(title: String, needsYou: String?, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontWeight = FontWeight.SemiBold, maxLines = maxLines, modifier = Modifier.weight(1f, fill = false))
        if (needsYou != null) {
            Spacer(Modifier.width(6.dp))
            AttentionDot(needsYou)
        }
    }
}

/** The words TalkBack reads for each dot. */
internal object NeedsYou {
    const val SOMEONE = "Someone is waiting for your answer"
    const val CALENDAR = "Something here is waiting for your answer"
    const val YOUR_TURN = "Your turn"
    const val ASKING_TO_JOIN = "Asking to join"
    const val ANSWER = "Waiting for your answer"
    const val APPROVAL = "Waiting for your approval"
    const val CONFIRM = "Waiting for you to confirm"
    const val NEW_IN_FAMILY = "Something new in this family"
}
