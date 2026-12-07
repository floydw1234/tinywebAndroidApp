package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException

/** Mirror of iOS LaunchResilienceTests for the retry driver, classification and banner. */
class RefreshRetryTest {

    private fun http(status: Int) = NodeHttpException("users", status, """{"error":"x"}""")

    private fun runner(delays: MutableList<Long>) = RefreshStepRunner { delays += it }

    @Test fun getStepHttp503TwiceThenSuccess() {
        val delays = mutableListOf<Long>()
        var attempts = 0
        val err = runner(delays).runStep(idempotent = true) {
            attempts++
            if (attempts <= 2) throw http(503)
        }
        assertNull(err)
        assertEquals(3, attempts)
        assertEquals(listOf(2_000L, 4_000L), delays)
    }

    @Test fun getStepDecodeFailureOnceThenSuccess() {
        val delays = mutableListOf<Long>()
        var attempts = 0
        val err = runner(delays).runStep(idempotent = true) {
            attempts++
            if (attempts == 1) throw BodyDecodeException("garbled")
        }
        assertNull(err)
        assertEquals(2, attempts)
        assertEquals(listOf(2_000L), delays)
    }

    @Test fun legacyDecodeSurfacesAreRetryableForGetSteps() {
        // The surfaces the wire parsers actually throw on malformed bodies.
        assertTrue(RefreshRetry.isRefreshRetryable(IllegalStateException("The family box sent an incomplete reply. Try again."), idempotent = true))
        assertTrue(RefreshRetry.isRefreshRetryable(IllegalArgumentException("truncated bytes field"), idempotent = true))
        assertFalse(RefreshRetry.isRefreshRetryable(IllegalStateException("The family box sent an incomplete reply. Try again."), idempotent = false))
        assertEquals("garbled reply", RefreshRetry.errorKindLabel(IllegalArgumentException("truncated varint")))
    }

    @Test fun getStepHttp404ExactlyOneAttempt() {
        val delays = mutableListOf<Long>()
        var attempts = 0
        val err = runner(delays).runStep(idempotent = true) { attempts++; throw http(404) }
        assertEquals(1, attempts)
        assertTrue(delays.isEmpty())
        assertEquals("not found", RefreshRetry.errorKindLabel(err))
    }

    @Test fun getStepHttp500ExactlyOneAttempt() {
        var attempts = 0
        val err = runner(mutableListOf()).runStep(idempotent = true) { attempts++; throw http(500) }
        assertEquals(1, attempts)
        assertEquals("server error", RefreshRetry.errorKindLabel(err))
    }

    @Test fun writeStepHttp503ExactlyOneAttempt() {
        var attempts = 0
        val err = runner(mutableListOf()).runStep(idempotent = false) { attempts++; throw http(503) }
        assertEquals(1, attempts)
        assertEquals("server busy", RefreshRetry.errorKindLabel(err))
    }

    @Test fun getStepPinErrorNeverRetried() {
        val delays = mutableListOf<Long>()
        var attempts = 0
        val err = runner(delays).runStep(idempotent = true) { attempts++; throw TlsPinException("pin mismatch") }
        assertEquals(1, attempts)
        assertTrue(delays.isEmpty())
        assertEquals("security check failed", RefreshRetry.errorKindLabel(err))
        assertFalse(RefreshRetry.isRefreshRetryable(TlsPinException("x"), idempotent = true))
        // Wrapped pin failures classify the same (unwrap through the cause chain).
        val wrapped = IOException("handshake failed", TlsPinException("pin mismatch"))
        assertTrue(RefreshRetry.isCertificateOrPinError(wrapped))
        assertFalse(RefreshRetry.isRefreshRetryable(wrapped, idempotent = true))
        assertEquals("security check failed", RefreshRetry.errorKindLabel(wrapped))
    }

    @Test fun transportFailureRetriedWithFullBackoffSchedule() {
        val delays = mutableListOf<Long>()
        var attempts = 0
        val err = runner(delays).runStep(idempotent = true) { attempts++; throw ConnectException("refused") }
        assertEquals(5, attempts)
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 16_000L), delays)
        assertEquals("connection problem", RefreshRetry.errorKindLabel(err))
    }

    @Test fun transportFailureRetriesForWriteStepsToo() {
        val delays = mutableListOf<Long>()
        var attempts = 0
        val err = runner(delays).runStep(idempotent = false) {
            attempts++
            if (attempts <= 2) throw SocketTimeoutException("timed out")
        }
        assertNull(err)
        assertEquals(3, attempts)
        assertEquals(listOf(2_000L, 4_000L), delays)
    }

    @Test fun postPassSuccessClearsBannerEntry() {
        val delays = mutableListOf<Long>()
        val r = runner(delays)
        var attempts = 0
        // Fail the whole main pass (initial + 4 retries), succeed on the post-pass attempt.
        val mainErr = r.runStep(idempotent = true) {
            attempts++
            if (attempts <= 5) throw http(503)
        }
        assertEquals(5, attempts)
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 16_000L), delays)
        val failures = linkedMapOf<String, Throwable>("Members" to mainErr!!)
        val postErr = r.runOnce {
            attempts++
            if (attempts <= 5) throw http(503)
        }
        assertNull(postErr)
        if (postErr == null) failures.remove("Members") else failures["Members"] = postErr
        assertEquals(6, attempts)
        assertNull(RefreshRetry.bannerText(failures.entries.map { it.key to it.value }))
    }

    @Test fun postPassFailureKeepsBannerEntryWithKind() {
        val r = runner(mutableListOf())
        var attempts = 0
        val mainErr = r.runStep(idempotent = true) { attempts++; throw http(503) }
        val failures = linkedMapOf<String, Throwable>("Members" to mainErr!!)
        val postErr = r.runOnce { attempts++; throw http(503) }
        if (postErr == null) failures.remove("Members") else failures["Members"] = postErr
        assertEquals(6, attempts)
        assertEquals(
            "Some things could not be loaded: Members (server busy). Pull to refresh to try again.",
            RefreshRetry.bannerText(failures.entries.map { it.key to it.value }),
        )
    }

    @Test fun bannerNamesConnectionProblemAndOmitsKindWhenUnknown() {
        assertEquals(
            "Some things could not be loaded: Members (connection problem). Pull to refresh to try again.",
            RefreshRetry.bannerText(listOf("Members" to ConnectException("refused"))),
        )
        assertEquals(
            "Some things could not be loaded: Games. Pull to refresh to try again.",
            RefreshRetry.bannerText(listOf("Games" to IllegalStateException("boom"))),
        )
        assertNull(RefreshRetry.errorKindLabel(IllegalStateException("boom")))
        assertNull(RefreshRetry.bannerText(emptyList()))
    }

    @Test fun kindLabelsCoverEveryClass() {
        assertEquals("server busy", RefreshRetry.errorKindLabel(http(502)))
        assertEquals("server busy", RefreshRetry.errorKindLabel(http(504)))
        assertEquals("garbled reply", RefreshRetry.errorKindLabel(BodyDecodeException("x")))
        assertEquals("not found", RefreshRetry.errorKindLabel(http(404)))
        assertEquals("server error", RefreshRetry.errorKindLabel(http(500)))
    }
}
