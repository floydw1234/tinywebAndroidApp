package win.tinyweb.tinyweb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import win.tinyweb.wire.Crypto
import win.tinyweb.wire.ContentTypes
import win.tinyweb.wire.Hex
import win.tinyweb.wire.Identity
import win.tinyweb.wire.HumanError
import win.tinyweb.wire.NodePhotoComment
import win.tinyweb.wire.NodePhotoPost
import win.tinyweb.wire.PhotoWallSeen
import win.tinyweb.wire.Photos

/** The photo wall: its posts, pictures and comments. */
class PhotosController internal constructor(private val host: FeatureHost) {

    private val state: UiState get() = host.state.value

    private fun photoSeenPrefs() =
        host.app.getSharedPreferences(FamilyStateManifest.PHOTO_SEEN_PREFS, android.content.Context.MODE_PRIVATE)

    private fun photoSeenKey(familyId: String): String =
        host.neighborhoodUrl?.let { FamilyStateManifest.photoSeenKey(familyId, it) }
            ?: FamilyStateManifest.photoSeenKey(familyId)

    private fun photoSeenMarker(): String? {
        val fam = host.family() ?: return null
        return photoSeenPrefs().getString(photoSeenKey(fam.id), null)
    }

    fun recomputeUnseenPhotoCount() {
        val fam = host.family()
        if (fam == null) { host.update { it.copy(unseenPhotoCount = 0) }; return }
        val count = PhotoWallSeen.unseenCount(state.wallPosts, host.identity()?.memberHex(), photoSeenMarker())
        host.update { it.copy(unseenPhotoCount = count) }
    }

    fun markPhotoWallSeen() {
        val fam = host.family() ?: return
        val newest = state.wallPosts.firstOrNull() ?: return
        photoSeenPrefs().edit().putString(photoSeenKey(fam.id), PhotoWallSeen.markerString(newest)).apply()
        recomputeUnseenPhotoCount()
    }

    fun openPhotoWall() {
        host.update { it.copy(screen = Screen.PHOTO_WALL) }
        host.scope.launch {
            try { refreshPhotoPostsInternal() } catch (e: Exception) { /* already surfaced in state */ }
            markPhotoWallSeen()
        }
    }

    fun openPhotoDetail(post: NodePhotoPost) {
        host.update { it.copy(photoDetailBlobId = post.blobId.lowercase(), screen = Screen.PHOTO_DETAIL) }
        loadFeedComments(post.blobId)
    }

    fun backToPhotoWall() { host.update { it.copy(screen = Screen.PHOTO_WALL) } }

    /** Reloads the wall now, on the caller's coroutine (the dots reload waits for it). */
    suspend fun refreshPhotoPostsNow() = refreshPhotoPostsInternal()

    /**
     * The light check's photo step: only the wall's post list (one small
     * request, no pictures), so a new photo lights the Photo Wall dot.
     * Family boxes write no notice for a new photo, so the notice check
     * alone cannot see one. A failure keeps the last known wall quietly.
     */
    suspend fun checkPhotoPostsQuietly(id: Identity) {
        val fetched = try { withContext(Dispatchers.IO) { host.client().photoPosts(id) } } catch (e: Exception) {
            android.util.Log.w("TinyWebPhotos", "dots: photo list check failed: ${HumanError.detail(e)}"); return
        }
        val sorted = Photos.sortedPosts(fetched)
        if (sorted != state.wallPosts) host.update { it.copy(wallPosts = sorted) }
        recomputeUnseenPhotoCount()
    }

    fun refreshPhotoPosts() {
        host.scope.launch {
            try { refreshPhotoPostsInternal() } catch (e: Exception) { /* surfaced in state */ }
        }
    }

    /** Loads the wall feed + strip. A failure keeps last-good posts and records photoWallError — never renders as "wall is empty". */
    private suspend fun refreshPhotoPostsInternal() {
        val id = host.identity() ?: return
        if (!id.enrolled) return
        try {
            val fetched = withContext(Dispatchers.IO) { host.client().photoPosts(id) }
            host.update { it.copy(wallPosts = Photos.sortedPosts(fetched), photoWallError = null) }
            recomputeUnseenPhotoCount()
        } catch (e: Exception) {
            android.util.Log.e("TinyWebPhotos", "photo wall fetch failed; keeping last known wall: ${HumanError.detail(e)}", e)
            host.update { it.copy(photoWallError = HumanError.forThrowable(e)) }
        }
        loadPhotoWallStripInternal(id)
    }

    /** Wall strip: live photo announcements via GET /content/recent?content_type=165, newest version per blob wins. */
    private suspend fun loadPhotoWallStripInternal(id: Identity) {
        try {
            val fetched = withContext(Dispatchers.IO) { host.client().contentRecent(id, id.memberHex(), win.tinyweb.wire.ContentTypes.BLOB_ANNOUNCEMENT, 100) }
            val records = fetched.filter { it.contentType == win.tinyweb.wire.ContentTypes.BLOB_ANNOUNCEMENT }
                .map { Photos.blobAnnouncementInEnvelope(it.envelope) }
            host.update { it.copy(wallPhotos = Photos.wallPhotos(records)) }
        } catch (e: Exception) {
            android.util.Log.e("TinyWebPhotos", "photo wall strip fetch failed: ${HumanError.detail(e)}", e)
            if (state.wallPosts.isEmpty()) host.update { it.copy(photoWallError = HumanError.forThrowable(e)) }
        }
    }

    /** Image bytes for one wall photo, cached as a Bitmap; failures land in wallPhotoFailedIds so the view can retry, never spin forever. */
    fun fetchWallPhotoImage(blobIdHex: String) {
        val idHex = blobIdHex.trim().lowercase()
        if (idHex.isEmpty() || state.photoImages.containsKey(idHex)) return
        val id = host.identity() ?: return
        if (!id.enrolled) return
        host.scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) { host.client().getBlob(id, idHex) }
                if (Hex.encode(Crypto.sha256(bytes)) != idHex) throw IllegalStateException("blob $idHex failed its content-hash check")
                val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: throw IllegalStateException("blob $idHex could not be decoded as an image")
                host.update { it.copy(photoImages = it.photoImages + (idHex to bmp), wallPhotoFailedIds = it.wallPhotoFailedIds - idHex) }
            } catch (e: Exception) {
                android.util.Log.e("TinyWebPhotos", "wall photo fetch failed for blob ${idHex.take(8)}: ${HumanError.detail(e)}", e)
                host.update { it.copy(wallPhotoFailedIds = it.wallPhotoFailedIds + idHex) }
            }
        }
    }

    fun loadFeedComments(blobIdHex: String) {
        val idHex = blobIdHex.trim().lowercase()
        val id = host.identity() ?: return
        if (!id.enrolled || idHex.isEmpty()) return
        host.update { it.copy(feedCommentErrors = it.feedCommentErrors - idHex) }
        host.scope.launch {
            try {
                val fetched = withContext(Dispatchers.IO) { host.client().photoComments(id, idHex, 0L) }
                host.update { it.copy(feedComments = it.feedComments + (idHex to fetched)) }
                mergeFeedCommentsFromRecent(id, idHex)
            } catch (e: Exception) {
                android.util.Log.e("TinyWebPhotos", "photo comments fetch failed: ${HumanError.detail(e)}", e)
                host.update { it.copy(feedCommentErrors = it.feedCommentErrors + (idHex to HumanError.forThrowable(e))) }
            }
        }
    }

    /**
     * Type-176 freshness merge, mirroring iOS: comments for this
     * photo that ride `/content/recent` but that the dedicated read
     * might not have indexed yet are merged in. A failed merge
     * fetch keeps the dedicated list, never an error.
     */
    private suspend fun mergeFeedCommentsFromRecent(id: Identity, idHex: String) {
        try {
            val fetched = withContext(Dispatchers.IO) {
                host.client().contentRecent(id, id.deviceHex(), ContentTypes.PHOTO_COMMENT, 200)
            }
            var roster = state.householdDevices
            if (roster.isEmpty()) {
                try {
                    val devices = withContext(Dispatchers.IO) { host.client().householdDevices(id) }
                    roster = devices.members
                    host.update { it.copy(householdDevices = devices.members, householdFounderHex = devices.founderMemberPubkey) }
                } catch (e: Exception) { /* attribution falls back to my own device only */ }
            }
            val existing = state.feedComments[idHex] ?: emptyList()
            val merged = Photos.mergeCommentsFromRecent(existing, fetched, idHex, roster, id.memberHex(), id.deviceHex())
            host.update { it.copy(feedComments = it.feedComments + (idHex to merged)) }
        } catch (e: Exception) {
            android.util.Log.e("TinyWebPhotos", "photo comment merge fetch failed: ${HumanError.detail(e)}", e)
        }
    }

    fun sendFeedComment(blobIdHex: String, text: String, onSent: () -> Unit = {}) {
        val trimmed = text.trim()
        val idHex = blobIdHex.trim().lowercase()
        if (trimmed.isEmpty() || idHex.isEmpty()) return
        if (idHex in state.feedCommentPosting) return
        host.update { it.copy(feedCommentErrors = it.feedCommentErrors - idHex, feedCommentPosting = it.feedCommentPosting + idHex) }
        host.request(
            failing = { e ->
                android.util.Log.e("TinyWebPhotos", "photo comment post failed: ${HumanError.detail(e)}", e)
                host.update { it.copy(feedCommentErrors = it.feedCommentErrors + (idHex to HumanError.forThrowable(e))) }
            },
            always = { host.update { it.copy(feedCommentPosting = it.feedCommentPosting - idHex) } },
        ) { id ->
            withContext(Dispatchers.IO) {
                val env = Photos.buildPhotoCommentEnvelope(id, idHex, trimmed, System.currentTimeMillis() / 1000)
                host.client().submitPhotoComment(id, env)
            }
            onSent()
            loadFeedComments(idHex)
        }
    }

    /**
     * Prepares a picked photo and posts it: JPEG bytes are
     * announced (165) then uploaded, THEN the signed 184 post
     * carries the caption. Every failure lands in
     * wallPhotoPostError in plain words — never silent.
     */
    fun postWallPhoto(imageData: ByteArray, caption: String) {
        if (state.isPostingWallPhoto) return
        val id = host.identity()
        if (id == null || !id.enrolled) {
            host.update { it.copy(wallPhotoPostError = "That photo couldn't be posted. ${HumanError.NOT_A_MEMBER}") }
            return
        }
        host.update { it.copy(wallPhotoPostError = null, isPostingWallPhoto = true) }
        val trimmedCaption = caption.trim()
        host.scope.launch {
            try {
                val blobIdHex = withContext(Dispatchers.IO) {
                    val jpeg = PhotoWallImagePrep.prepareJPEG(imageData)
                    val blobId = Hex.encode(Crypto.sha256(jpeg))
                    val announcement = Photos.buildBlobAnnouncementEnvelope(id, jpeg, kind = "photo", filename = "", now = System.currentTimeMillis() / 1000)
                    host.client().submitContent(id, announcement)
                    host.client().putBlob(id, blobId, jpeg)
                    blobId
                }
                try {
                    withContext(Dispatchers.IO) {
                        val env = Photos.buildPhotoPostEnvelope(id, blobIdHex, trimmedCaption, System.currentTimeMillis() / 1000)
                        host.client().submitPhotoPost(id, env)
                    }
                } catch (e: Exception) {
                    android.util.Log.e("TinyWebPhotos", "photo post submit failed after upload: ${HumanError.detail(e)}", e)
                    host.update { it.copy(wallPhotoPostError = "Your photo is on the wall, but it was posted without its caption — the caption couldn't be saved. ${HumanError.forThrowable(e)}") }
                }
                refreshPhotoPostsInternal()
            } catch (e: PhotoWallImagePrep.PrepException) {
                android.util.Log.e("TinyWebPhotos", "photo prep failed: ${e.message}", e)
                host.update { it.copy(wallPhotoPostError = "That photo couldn't be posted. ${e.message}") }
            } catch (e: Exception) {
                android.util.Log.e("TinyWebPhotos", "photo post failed: ${HumanError.detail(e)}", e)
                host.update { it.copy(wallPhotoPostError = "That photo couldn't be posted. ${HumanError.forThrowable(e)}") }
            } finally {
                host.update { it.copy(isPostingWallPhoto = false) }
            }
        }
    }
}
