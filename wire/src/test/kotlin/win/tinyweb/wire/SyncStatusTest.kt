package win.tinyweb.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncStatusTest {

    @Test
    fun parseEmptyPeers() {
        val json = """{"own_records":12,"own_blobs":3,"peers":[]}"""
        val st = parseSyncStatus(json)
        assertEquals(12L, st.ownRecords)
        assertEquals(3L, st.ownBlobs)
        assertTrue(st.peers.isEmpty())
    }

    @Test
    fun parsePeerInSync() {
        val json = """
            {
              "own_records": 42,
              "own_blobs": 7,
              "peers": [
                {
                  "hostname": "box-b.home",
                  "api_port": 8003,
                  "trusted": true,
                  "last_round_unix": 1700000000,
                  "in_sync": true,
                  "pulled": 2,
                  "refused": 0,
                  "blobs": 3,
                  "blobs_refused": 0,
                  "error": null
                }
              ]
            }
        """.trimIndent()
        val st = parseSyncStatus(json)
        assertEquals(1, st.peers.size)
        val p = st.peers[0]
        assertEquals("box-b.home", p.hostname)
        assertTrue(p.trusted)
        assertEquals(1700000000L, p.lastRoundUnix)
        assertEquals(true, p.inSync)
        assertEquals("In sync", syncPeerDetailLine(p))
    }

    @Test
    fun parsePeerWithError() {
        val json = """
            {
              "own_records": 1,
              "own_blobs": 0,
              "peers": [
                {
                  "hostname": "peer-down",
                  "api_port": 8004,
                  "trusted": false,
                  "last_round_unix": null,
                  "in_sync": null,
                  "pulled": null,
                  "refused": null,
                  "blobs": null,
                  "blobs_refused": null,
                  "error": "connection refused"
                }
              ]
            }
        """.trimIndent()
        val p = parseSyncStatus(json).peers.single()
        assertNull(p.inSync)
        assertEquals("connection refused", syncPeerDetailLine(p))
    }

    @Test
    fun parsePeerPulledRefusedWithBlobs() {
        val json = """
            {
              "own_records": 5,
              "own_blobs": 2,
              "peers": [
                {
                  "hostname": "other",
                  "api_port": 9,
                  "trusted": true,
                  "last_round_unix": 1,
                  "in_sync": false,
                  "pulled": 12,
                  "refused": 1,
                  "blobs": 3,
                  "blobs_refused": 0,
                  "error": null
                }
              ]
            }
        """.trimIndent()
        val p = parseSyncStatus(json).peers.single()
        assertEquals("Pulled 12 · Refused 1 · 3 photos/files", syncPeerDetailLine(p))
    }
}