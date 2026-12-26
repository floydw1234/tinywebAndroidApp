package win.tinyweb.tinyweb

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.ui.text.font.FontWeight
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

/** Screen-top row: a back arrow and the screen's name. No banner. */
@Composable
internal fun BackTitleRow(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
        }
        Text(title, style = MaterialTheme.typography.titleLarge)
    }
}

/** A room card in glass, matching the iPhone's cards. */
@Composable
internal fun GlassRoomCard(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.glass(RoundedCornerShape(24.dp)).clickable(onClick = onClick).padding(14.dp), content = content)
}

/** One full-width room card: icon, name, what is in it, and a dot when something in it needs you ([needsYou] says what). */
@Composable
internal fun RoomRow(icon: ImageVector, title: String, subtitle: String, needsYou: String? = null, onClick: () -> Unit) {
    GlassRoomCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(28.dp))
            Column(Modifier.weight(1f)) { TitleWithDot(title, needsYou); Text(subtitle) }
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * The dot that says something still needs you, on a room and on the
 * thing inside it. [description] says what, for TalkBack. Whether it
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
    const val GAME_ROOM = "Your turn in a game"
    const val FRONT_DOOR = "Someone is waiting for your answer"
    const val KITCHEN = "Something here is waiting for your answer"
    const val YOUR_TURN = "Your turn"
    const val ASKING_TO_JOIN = "Asking to join"
    const val ANSWER = "Waiting for your answer"
    const val APPROVAL = "Waiting for your approval"
    const val CONFIRM = "Waiting for you to confirm"
    const val NEW_IN_FAMILY = "Something new in this family"
}
