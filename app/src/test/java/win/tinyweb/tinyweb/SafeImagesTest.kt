package win.tinyweb.tinyweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeImagesTest {
    @Test
    fun anEnormousPictureIsDecodedSmallAndAnOrdinaryOneIsNot() {
        assertEquals(1, imageSampleSize(4000, 3000))
        assertEquals(1, imageSampleSize(4096, 4096))
        assertEquals(2, imageSampleSize(4032, 8064))
        for ((w, h) in listOf(65_535 to 65_535, 1 to 60_000, Int.MAX_VALUE to 1)) {
            assertTrue(maxOf(w, h) / imageSampleSize(w, h) <= IMAGE_MAX_SIDE)
        }
    }

    /** Pictures from the box go through the one bounded decoder. */
    @Test
    fun receivedPicturesAreNeverDecodedWhole() {
        assertFalse(modelSources().contains("BitmapFactory.decodeByteArray"))
        assertFalse(screenSection("TelephoneDrawingImage").contains("BitmapFactory.decodeByteArray"))
    }
}
