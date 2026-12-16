package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import win.tinyweb.wire.BlobAnnouncement
import win.tinyweb.wire.Hex
import win.tinyweb.wire.NodePhotoPost
import win.tinyweb.wire.NodeUser
import win.tinyweb.wire.PhotoWallSeen
import win.tinyweb.wire.Photos
import java.io.File

/** Photo wall UI: unseen-count logic, wall-strip derivation, and Living Room / screen wiring (no slideshow). */
class PhotosUiTest {

  private fun source(fileName: String): String {
    val candidates = listOf(
      File("src/main/java/win/tinyweb/tinyweb/$fileName"),
      File("app/src/main/java/win/tinyweb/tinyweb/$fileName"),
    )
    val file = candidates.firstOrNull { it.isFile }
      ?: error("$fileName not found from ${File("").absolutePath}")
    return file.readText()
  }

  private fun wireSource(fileName: String): String {
    val candidates = listOf(
      File("../wire/src/main/kotlin/win/tinyweb/wire/$fileName"),
      File("wire/src/main/kotlin/win/tinyweb/wire/$fileName"),
    )
    val file = candidates.firstOrNull { it.isFile }
      ?: error("$fileName not found from ${File("").absolutePath}")
    return file.readText()
  }

  private val aliceHex = "aa".repeat(32)
  private val bobHex = "bb".repeat(32)

  private fun post(blobHex: String, createdAt: Long, poster: String = bobHex): NodePhotoPost =
    NodePhotoPost(blobId = blobHex, posterMemberPubkey = poster, createdAt = createdAt)

  // ---- Unseen-count logic ----

  @Test
  fun unseenCountExcludesOwnPostsAndOrdersByMarker() {
    val posts = listOf(
      post("cc".repeat(32), 300L, poster = bobHex),
      post("11".repeat(32), 200L, poster = aliceHex),
      post("22".repeat(32), 100L, poster = bobHex),
    )
    assertEquals(2, PhotoWallSeen.unseenCount(posts, aliceHex, null))
    assertEquals(3, PhotoWallSeen.unseenCount(posts, null, null))
    val marker = PhotoWallSeen.markerString(posts[1])
    assertEquals("200:${"11".repeat(32)}", marker)
    assertEquals(1, PhotoWallSeen.unseenCount(posts, aliceHex, marker))
    // Same timestamp, greater blob id is strictly newer; equal is seen.
    val tied = listOf(post("dd".repeat(32), 200L, poster = bobHex))
    assertEquals(1, PhotoWallSeen.unseenCount(tied, aliceHex, marker))
    assertEquals(0, PhotoWallSeen.unseenCount(tied, aliceHex, PhotoWallSeen.markerString(tied[0])))
    assertEquals(0, PhotoWallSeen.unseenCount(posts, aliceHex, PhotoWallSeen.markerString(posts[0])))
  }

  @Test
  fun authorLabelAndCommentCountWording() {
    val members = listOf(NodeUser(aliceHex, "Alice"), NodeUser(bobHex, "Bob"))
    assertEquals("You", photoAuthorLabel(aliceHex.uppercase(), aliceHex, members))
    assertEquals("Bob", photoAuthorLabel(bobHex, aliceHex, members))
    assertEquals("cc".repeat(4), photoAuthorLabel("cc".repeat(32), aliceHex, members))
    assertEquals("1 comment", photoCommentCountLabel(1))
    assertEquals("0 comments", photoCommentCountLabel(0))
    assertEquals("4 comments", photoCommentCountLabel(4))
  }

  // ---- Wall-strip derivation ----

  private fun announcement(
    blobHex: String, kind: String = "photo", deleted: Boolean = false,
    createdAt: Long = 100L, updatedAt: Long = 100L,
  ): BlobAnnouncement = BlobAnnouncement(
    blobId = Hex.decode(blobHex), size = 42L, kind = kind, filename = "cat.jpg",
    senderMemberPubkey = Hex.decode(aliceHex), senderDevicePubkey = Hex.decode(bobHex),
    createdAt = createdAt, updatedAt = updatedAt, deleted = deleted,
  )

  @Test
  fun wallStripFiltersDeletedAndNonPhotoAndNewestPerBlobWins() {
    val wall = Photos.wallPhotos(
      listOf(
        announcement("11".repeat(32), createdAt = 100L, updatedAt = 100L),
        announcement("11".repeat(32), createdAt = 90L, updatedAt = 200L),
        announcement("22".repeat(32), deleted = true),
        announcement("33".repeat(32), kind = "video"),
        announcement("44".repeat(32), createdAt = 300L, updatedAt = 300L),
      )
    )
    assertEquals(listOf("44".repeat(32), "11".repeat(32)), wall.map { it.blobId })
    assertEquals(90L, wall[1].createdAt)
    assertEquals(aliceHex, wall[1].memberPubkey)
    assertNull(Photos.wallPhoto(announcement("22".repeat(32), deleted = true)))
  }

  @Test
  fun imagePrepCapsLongestSideAndNeverUpscales() {
    assertEquals(2048 to 1024, PhotoWallImagePrep.targetSize(4096, 2048))
    assertEquals(1024 to 2048, PhotoWallImagePrep.targetSize(2048, 4096))
    assertEquals(800 to 600, PhotoWallImagePrep.targetSize(800, 600))
    assertEquals(2048 to 2048, PhotoWallImagePrep.targetSize(2048, 2048))
    assertEquals(2048, PhotoWallImagePrep.MAX_LONGEST_SIDE)
    assertEquals(85, PhotoWallImagePrep.JPEG_QUALITY)
  }

  // ---- Wiring (ChoresUiTest / MonitoringUiTest source style) ----

  @Test
  fun livingRoomShowsPhotoWallTileGatedOnPhotosApp() {
    val main = source("MainActivity.kt")
    val livingStart = main.indexOf("private fun LivingRoomScreen")
    assertTrue(livingStart >= 0)
    val living = main.substring(livingStart, main.indexOf("private fun PhotoImageView", livingStart))
    assertTrue(living.contains("appOn(\"photos\")"))
    assertTrue(living.contains("\"Photo Wall\""))
    assertFalse(living.contains("Slideshow"))
    assertTrue(living.contains("s.unseenPhotoCount > 0"))
    assertTrue(living.contains("new"))
    assertTrue(living.contains("vm.openPhotoWall()"))
    assertFalse(living.contains("vm.openPhotoSlideshow()"))
    assertTrue(main.contains("Screen.PHOTO_WALL -> PhotoWallScreen"))
    assertTrue(main.contains("Screen.PHOTO_DETAIL -> PhotoDetailScreen"))
    assertFalse(main.contains("PHOTO_SLIDESHOW"))
    assertFalse(main.contains("PhotoSlideshowScreen"))
  }

  @Test
  fun noSlideshowRemainsInAppSources() {
    for (fileName in listOf("MainActivity.kt", "AppViewModel.kt", "Navigation.kt", "PhotoWall.kt")) {
      val text = source(fileName)
      assertFalse("$fileName must not mention Slideshow", text.contains("Slideshow"))
      assertFalse("$fileName must not mention slideshow", text.contains("slideshow"))
      assertFalse("$fileName must not mention PHOTO_SLIDESHOW", text.contains("PHOTO_SLIDESHOW"))
    }
    val vm = source("AppViewModel.kt")
    assertFalse(vm.contains("fun openPhotoSlideshow"))
  }

  @Test
  fun photoScreensMirrorFeedAndDetailWording() {
    val main = source("MainActivity.kt")
    assertTrue(main.contains("\"No photos on the wall yet.\""))
    assertTrue(main.contains("Photos couldn't load:"))
    assertTrue(main.contains("\"This photo couldn't load.\""))
    assertTrue(main.contains("\"Try again\""))
    assertTrue(main.contains("\"No comments yet\""))
    assertTrue(main.contains("\"Add a comment\""))
    assertTrue(main.contains("\"Write a comment\""))
    assertTrue(main.contains("\"Add a caption (optional)\""))
    assertTrue(main.contains("if (s.isPostingWallPhoto) \"Posting…\" else \"Post\""))
    assertTrue(main.contains("\"Add photo\"") || main.contains("else \"Add photo\""))
    assertFalse(main.contains("\"Paused\""))
    assertFalse(main.contains("PhotoWallSlideshow"))
  }

  @Test
  fun viewModelLoadsPostsStripImagesAndCommentsAndSurfacesErrors() {
    val vm = source("AppViewModel.kt")
    assertTrue(vm.contains("val wallPosts: List<NodePhotoPost>"))
    assertTrue(vm.contains("val wallPhotos: List<NodeWallPhoto>"))
    assertTrue(vm.contains("val unseenPhotoCount: Int"))
    assertTrue(vm.contains("val photoWallError: String?"))
    assertTrue(vm.contains("val wallPhotoPostError: String?"))
    assertTrue(vm.contains("val isPostingWallPhoto: Boolean"))
    assertTrue(vm.contains("client().photoPosts(id)"))
    assertTrue(vm.contains("client().photoComments(id, idHex, 0L)"))
    assertTrue(vm.contains("client().contentRecent"))
    assertTrue(vm.contains("Photos.wallPhotos(records)"))
    assertTrue(vm.contains("client().getBlob(id, idHex)"))
    assertTrue(vm.contains("PhotoWallImagePrep.prepareJPEG"))
    assertTrue(vm.contains("Photos.buildBlobAnnouncementEnvelope"))
    // Announce first, then PUT, then the 184 post.
    val postStart = vm.indexOf("fun postWallPhoto")
    val postFn = vm.substring(postStart, vm.indexOf("client().submitPhotoPost", postStart))
    assertTrue(postFn.indexOf("submitContent(id, announcement)") < postFn.indexOf("client().putBlob"))
    assertTrue(vm.contains("Photos.buildPhotoPostEnvelope"))
    assertTrue(vm.contains("Photos.buildPhotoCommentEnvelope"))
    assertTrue(vm.contains("FamilyStateManifest.photoSeenKey"))
    assertTrue(source("FamilyStateManifest.kt").contains("photos.seen.v1."))
    assertTrue(vm.contains("PhotoWallSeen.unseenCount"))
    assertTrue(vm.contains("HumanError.forThrowable(e)"))
    // Living Room entry refreshes photo posts, mirroring iOS.
    assertTrue(vm.contains("fun openLivingRoom() { _state.update { it.copy(screen = Screen.LIVING_ROOM) }; loadHouse(); loadWatch(); loadTv(); startTvPolling(); refreshPhotoPosts() }"))
  }

  @Test
  fun clientAndWireExposePhotoEndpoints() {
    val client = wireSource("NodeClient.kt")
    assertTrue(client.contains("fun photoPosts"))
    assertTrue(client.contains("\"/photo-posts\""))
    assertTrue(client.contains("fun photoComments"))
    assertTrue(client.contains("\"/photo-comments\""))
    assertTrue(client.contains("fun submitPhotoPost"))
    assertTrue(client.contains("fun submitPhotoComment"))
    val photos = wireSource("Photos.kt")
    assertTrue(photos.contains("ContentTypes.PHOTO_POST"))
    assertTrue(photos.contains("ContentTypes.PHOTO_COMMENT"))
    assertTrue(photos.contains("ContentTypes.BLOB_ANNOUNCEMENT"))
  }
}
