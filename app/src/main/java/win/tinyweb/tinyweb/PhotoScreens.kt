package win.tinyweb.tinyweb

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.filled.Add
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape

@Composable
private fun PhotoImageView(vm: AppViewModel, s: UiState, blobIdHex: String) {
    val id = blobIdHex.lowercase()
    LaunchedEffect(id) { vm.photos.fetchWallPhotoImage(id) }
    val bmp = s.photoImages[id]
    when {
        bmp != null -> Image(bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp)))
        s.wallPhotoFailedIds.contains(id) -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("This photo couldn't load.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = { vm.photos.fetchWallPhotoImage(id) }) { Text("Try again") }
        }
        else -> Text("Loading photo…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
    }
}

@Composable
private fun PhotoCommentList(vm: AppViewModel, s: UiState, blobIdHex: String) {
    val comments = s.feedComments[blobIdHex.lowercase()].orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        s.feedCommentErrors[blobIdHex.lowercase()]?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (comments.isEmpty()) Text("No comments yet", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        comments.forEach { comment ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(photoAuthorLabel(comment.memberPubkey, s.identity?.memberHex(), s.members), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                    Text(fmtTime(comment.createdAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(comment.text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun PhotoCommentComposer(vm: AppViewModel, s: UiState, blobIdHex: String) {
    var commentText by remember(blobIdHex) { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Add a comment", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(commentText, { commentText = it }, label = { Text("Write a comment") }, modifier = Modifier.weight(1f))
            Button(
                onClick = { val sent = commentText; vm.photos.sendFeedComment(blobIdHex, sent) { if (commentText == sent) commentText = "" } },
                enabled = commentText.isNotBlank() && blobIdHex.trim().lowercase() !in s.feedCommentPosting,
            ) { Text("Post") }
        }
    }
}

@Composable
private fun PhotoPostCard(vm: AppViewModel, s: UiState, post: win.tinyweb.wire.NodePhotoPost) {
    LaunchedEffect(post.blobId) { vm.photos.loadFeedComments(post.blobId) }
    Card(onClick = { vm.photos.openPhotoDetail(post) }, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(photoAuthorLabel(post.posterMemberPubkey, s.identity?.memberHex(), s.members), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(fmtTime(post.createdAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            PhotoImageView(vm, s, post.blobId)
            if (post.caption.isNotEmpty()) Text("${photoAuthorLabel(post.posterMemberPubkey, s.identity?.memberHex(), s.members)} ${post.caption}", style = MaterialTheme.typography.bodyMedium)
            Text(photoCommentCountLabel(post.commentCount), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PhotoCommentList(vm, s, post.blobId)
            PhotoCommentComposer(vm, s, post.blobId)
        }
    }
}

@Composable
internal fun PhotoWallScreen(vm: AppViewModel, s: UiState) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var pendingImageData by remember { mutableStateOf<ByteArray?>(null) }
    var captionDraft by remember { mutableStateOf("") }
    var showCaption by remember { mutableStateOf(false) }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            // A failed load hands over empty data on purpose: image
            // preparation then fails with the plain unreadable-photo
            // error in the feed instead of the pick failing silently.
            pendingImageData = try {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
            } catch (e: Exception) { ByteArray(0) }
            captionDraft = ""
            showCaption = true
        }
    }
    Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (vm.isClan()) BackTitleRow("Photos", onBack = { vm.goBack() }) else TabTitleRow(AppTab.PHOTOS.title)
        Button(onClick = { picker.launch("image/*") }, enabled = !s.isPostingWallPhoto) { Text(if (s.isPostingWallPhoto) "Posting…" else "Add photo") }
        s.wallPhotoPostError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (s.wallPosts.isEmpty()) {
            if (s.photoWallError != null) Text("Photos couldn't load: ${s.photoWallError}", color = MaterialTheme.colorScheme.error)
            else Text("No photos yet. Add the first one above.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            s.photoWallError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            s.wallPosts.forEach { post -> PhotoPostCard(vm, s, post) }
        }
    }
    if (showCaption) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!s.isPostingWallPhoto) showCaption = false },
            title = { Text("New Photo") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    pendingImageData?.let { bytes ->
                        val bmp = remember(bytes) { android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
                        if (bmp != null) Image(bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxWidth())
                    }
                    OutlinedTextField(captionDraft, { captionDraft = it }, label = { Text("Add a caption (optional)") })
                }
            },
            confirmButton = {
                Button(
                    onClick = { val pending = pendingImageData; val caption = captionDraft; if (pending != null) vm.photos.postWallPhoto(pending, caption); showCaption = false },
                    enabled = !s.isPostingWallPhoto && pendingImageData != null,
                ) { Text(if (s.isPostingWallPhoto) "Posting…" else "Post") }
            },
            dismissButton = { TextButton(onClick = { showCaption = false }, enabled = !s.isPostingWallPhoto) { Text("Cancel") } },
        )
    }
}

@Composable
internal fun PhotoDetailScreen(vm: AppViewModel, s: UiState) {
    val post = s.wallPosts.firstOrNull { it.blobId.equals(s.photoDetailBlobId, ignoreCase = true) }
    Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BackTitleRow("Photo", onBack = { vm.goBack() })
        if (post == null) {
            Text("This photo isn't on the wall anymore.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            LaunchedEffect(post.blobId) { vm.photos.loadFeedComments(post.blobId) }
            PhotoImageView(vm, s, post.blobId)
            if (post.caption.isNotEmpty()) Text("${photoAuthorLabel(post.posterMemberPubkey, s.identity?.memberHex(), s.members)} ${post.caption}", style = MaterialTheme.typography.bodyMedium)
            Text("Comments", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            PhotoCommentList(vm, s, post.blobId)
            PhotoCommentComposer(vm, s, post.blobId)
        }
    }
}
