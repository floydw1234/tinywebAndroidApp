package win.tinyweb.tinyweb

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Clear
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color

@Composable
internal fun TelephoneDrawingImage(vm: AppViewModel, blobIdHex: String) {
    var bitmap by remember(blobIdHex) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var requested by remember(blobIdHex) { mutableStateOf(false) }
    if (!requested) {
        requested = true
        vm.games.loadTelephoneDrawing(blobIdHex) { bytes ->
            if (bytes != null) {
                bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        }
    }
    Box(
        Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(10.dp)),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxWidth())
        } else {
            Text("Loading the page…", modifier = Modifier.padding(24.dp), color = Color.Gray)
        }
    }
}

@Composable
private fun TelephoneEntryView(
    vm: AppViewModel,
    entry: win.tinyweb.wire.TelephoneEntry,
    showAuthor: Boolean,
    nameOf: (Int) -> String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val blobHex = entry.blobIdHex
        val phraseText = entry.text
        if (entry.isDrawing && blobHex != null) {
            TelephoneDrawingImage(vm, blobHex)
        } else if (phraseText != null) {
            Text(
                phraseText,
                modifier = Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
                    .padding(10.dp),
            )
        }
        if (showAuthor) {
            Text(
                if (entry.isDrawing) "drawn by ${nameOf(entry.seat)}" else "written by ${nameOf(entry.seat)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun TelephoneDrawPad(onDone: (ByteArray) -> Unit, buttonText: String = "Pass the book") {
    var paths by remember { mutableStateOf<List<List<Offset>>>(emptyList()) }
    var current by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var padSize by remember { mutableStateOf(IntSize.Zero) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(
            Modifier.fillMaxWidth().height(280.dp)
                .background(Color.White, RoundedCornerShape(10.dp))
                .onSizeChanged { padSize = it }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { current = listOf(it) },
                        onDrag = { change, _ -> current = current + change.position },
                        onDragEnd = {
                            if (current.isNotEmpty()) {
                                paths = paths + listOf(current)
                                current = emptyList()
                            }
                        },
                        onDragCancel = { current = emptyList() },
                    )
                },
        ) {
            for (stroke in paths + listOf(current)) {
                if (stroke.size > 1) {
                    val path = Path()
                    path.moveTo(stroke.first().x, stroke.first().y)
                    for (pt in stroke.drop(1)) path.lineTo(pt.x, pt.y)
                    drawPath(
                        path, Color.Black,
                        style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                } else if (stroke.size == 1) {
                    drawCircle(Color.Black, radius = 3f, center = stroke.first())
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            OutlinedButton(onClick = { paths = emptyList(); current = emptyList() }) { IconText(Icons.Filled.Clear, "Clear") }
            Button(
                enabled = paths.isNotEmpty() && padSize != IntSize.Zero,
                onClick = { onDone(renderTelephonePng(paths, padSize)) },
            ) { IconText(Icons.AutoMirrored.Filled.Send, buttonText) }
        }
    }
}

/** Render the pad's strokes to a white-ground PNG, the
 *  same page on every phone. */
private fun renderTelephonePng(paths: List<List<Offset>>, padSize: IntSize): ByteArray {
    val w = 640
    val h = 560
    val bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    canvas.drawColor(android.graphics.Color.WHITE)
    val paint = android.graphics.Paint().apply {
        color = android.graphics.Color.BLACK
        strokeWidth = 6f
        style = android.graphics.Paint.Style.STROKE
        strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND
        isAntiAlias = true
    }
    val sx = w.toFloat() / padSize.width.coerceAtLeast(1)
    val sy = h.toFloat() / padSize.height.coerceAtLeast(1)
    for (stroke in paths) {
        if (stroke.size < 2) continue
        val path = android.graphics.Path()
        path.moveTo(stroke.first().x * sx, stroke.first().y * sy)
        for (pt in stroke.drop(1)) path.lineTo(pt.x * sx, pt.y * sy)
        canvas.drawPath(path, paint)
    }
    val out = java.io.ByteArrayOutputStream()
    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
    return out.toByteArray()
}

/**
 * Drawing telephone: hold a book, see only its last page,
 * add yours — a phrase, or a drawing of the phrase you
 * were handed. When the books come home, everyone reads
 * them all.
 */
@Composable
internal fun TelephoneBoard(vm: AppViewModel, s: UiState, g: win.tinyweb.wire.FoldedGame) {
    val t = g.telephone ?: return
    val meHex = s.identity?.memberHex()
    val mySeat = g.players.indexOfFirst { it.equals(meHex, ignoreCase = true) }
    fun nameOf(seat: Int): String {
        val hex = g.players.getOrNull(seat) ?: return "Someone"
        return s.members.firstOrNull { it.pubkeyHex.equals(hex, ignoreCase = true) }?.username ?: "Someone"
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (g.finished || t.isComplete) {
            Text("The books are home — read them all.", fontWeight = FontWeight.SemiBold)
            for (b in t.books.indices) {
                Column(
                    Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("${nameOf(b)}'s book", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    for (entry in t.books[b]) {
                        TelephoneEntryView(vm, entry, true) { seat -> nameOf(seat) }
                    }
                }
            }
        } else if (mySeat >= 0 && t.bookInHand(mySeat) != null) {
            val book = t.bookInHand(mySeat)!!
            Text(
                if (book == mySeat) "Your book is in your hands." else "You're holding ${nameOf(book)}'s book.",
                fontWeight = FontWeight.SemiBold,
            )
            val last = t.books[book].lastOrNull()
            if (last != null) {
                Text(
                    if (last.isDrawing) "The last page is a drawing:" else "The last page says:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TelephoneEntryView(vm, last, false) { seat -> nameOf(seat) }
            }
            if (t.expectedIsDrawing(book)) {
                Text(
                    "Draw it — the next person has to guess what it is.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TelephoneDrawPad(onDone = { png -> vm.games.postTelephoneDrawing(g, png) })
            } else {
                var phrase by remember(g.gameIdHex, t.books[book].size) { mutableStateOf("") }
                Text(
                    if (t.books[book].isEmpty()) {
                        "Start the book: write a phrase for the next person to draw."
                    } else {
                        "What is this drawing? Write your best guess — it becomes the next phrase."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    phrase, { phrase = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("A phrase…") },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "${phrase.codePointCount(0, phrase.length)}/${win.tinyweb.wire.Telephone.MAX_PHRASE_LENGTH}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        enabled = !s.busy && phrase.isNotBlank() &&
                            phrase.codePointCount(0, phrase.length) <= win.tinyweb.wire.Telephone.MAX_PHRASE_LENGTH,
                        onClick = {
                            val sent = phrase
                            vm.games.postTelephonePhrase(g, sent) { if (phrase == sent) phrase = "" }
                        },
                    ) { IconText(Icons.AutoMirrored.Filled.Send, "Pass the book") }
                }
            }
        } else {
            Text(
                "The books are out of your hands right now.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (b in t.books.indices) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${nameOf(b)}'s book")
                    Text(
                        "${t.books[b].size} of ${t.playerCount} pages",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
