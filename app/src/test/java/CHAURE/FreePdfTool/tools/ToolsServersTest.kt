package CHAURE.FreePdfTool.tools

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files

// JVM tests for the LAN servers behind "Share over Wi-Fi" and the collaborative
// whiteboard: real sockets + HTTP on 127.0.0.1.
class ToolsServersTest {

    private data class Resp(val code: Int, val body: ByteArray, val headers: Map<String, String>) {
        val text: String get() = String(body, Charsets.UTF_8)
        fun header(name: String): String? = headers[name.lowercase()]
    }

    private fun call(url: String, method: String = "GET", extra: Map<String, String> = emptyMap(), body: ByteArray? = null): Resp {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 4000
        conn.readTimeout = 4000
        conn.useCaches = false
        conn.instanceFollowRedirects = false
        for ((k, v) in extra) conn.setRequestProperty(k, v)
        if (body != null) {
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val bytes = stream?.use { input ->
            val bos = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                bos.write(buf, 0, n)
            }
            bos.toByteArray()
        } ?: ByteArray(0)
        val headers = HashMap<String, String>()
        for ((k, v) in conn.headerFields) if (k != null && v != null) headers[k.lowercase()] = v.joinToString(", ")
        conn.disconnect()
        return Resp(code, bytes, headers)
    }

    private fun tokenOf(shareUrl: String): String =
        Regex("[?&]t=([0-9a-fA-F]+)").find(shareUrl)?.groupValues?.get(1) ?: error("no token in $shareUrl")

    @Test
    fun httpWireParsesQueriesAndPrivateAddresses() {
        val (path, q) = HttpWire.parseQuery("/draw?t=abc123&since=7")
        assertEquals("/draw", path)
        assertEquals("abc123", q["t"])
        assertEquals("7", q["since"])
        val (path2, q2) = HttpWire.parseQuery("/index.html")
        assertEquals("/index.html", path2)
        assertTrue(q2.isEmpty())
        assertTrue(LanAddress.isPrivate("192.168.1.20"))
        assertTrue(LanAddress.isPrivate("10.0.0.5"))
        assertTrue(LanAddress.isPrivate("172.16.4.9"))
        assertFalse(LanAddress.isPrivate("127.0.0.1"))
        assertFalse(LanAddress.isPrivate("8.8.8.8"))
        assertEquals(16, HttpWire.randomToken(8).length)
        assertEquals(32, HttpWire.randomToken(16).length)
        assertTrue(HttpWire.randomToken(8) != HttpWire.randomToken(8))
    }

    @Test
    fun p2pShareServesFilesOnlyWithValidToken() {
        val dir = Files.createTempDirectory("fpt-p2p-test").toFile()
        try {
            val textFile = File(dir, "hello notes.txt").apply { writeText("Hello FreePdfTool P2P") }
            val binFile = File(dir, "data.bin").apply { writeBytes(ByteArray(5000) { (it % 251).toByte() }) }
            val uniFile = File(dir, "résumé & notes.pdf").apply { writeBytes(ByteArray(600) { 7 }) }
            val srv = P2pShareServer(listOf(
                SharedFile("hello notes.txt", textFile),
                SharedFile("data.bin", binFile),
                SharedFile("résumé & notes.pdf", uniFile),
            )).start()
            try {
                assertEquals(3, srv.sharedFiles.size)
                val token = tokenOf(srv.shareUrl)
                assertTrue(srv.shareUrl.startsWith("http://"))
                assertTrue(srv.shareUrl.contains("/?t=$token"))
                val base = "http://127.0.0.1:${srv.port}"

                // Listing: only with token.
                val home = call("$base/?t=$token")
                assertEquals(200, home.code)
                assertTrue(home.header("content-type").orEmpty().startsWith("text/html"))
                assertTrue(home.text.contains("Shared files"))
                assertTrue(home.text.contains("hello notes.txt"))
                assertTrue(home.text.contains("résumé &amp; notes.pdf"))
                assertTrue(home.text.contains("/d/0?t=$token"))
                assertEquals(403, call("$base/").code)
                assertEquals(403, call("$base/?t=wrongtoken").code)
                assertEquals(403, call("$base/d/0").code)
                assertEquals(204, call("$base/favicon.ico").code)
                assertEquals(404, call("$base/unknown?t=$token").code)
                assertEquals(405, call("$base/?t=$token", method = "POST", body = ByteArray(0)).code)

                // File download.
                val txt = call("$base/d/0?t=$token")
                assertEquals(200, txt.code)
                assertEquals("Hello FreePdfTool P2P", txt.text)
                assertTrue(txt.header("content-type").orEmpty().startsWith("text/plain"))
                assertTrue(txt.header("content-disposition").orEmpty().contains("attachment"))
                assertTrue(txt.header("content-disposition").orEmpty().contains("hello notes.txt"))
                assertTrue(txt.header("content-disposition").orEmpty().contains("filename*=UTF-8''"))
                assertEquals("bytes", txt.header("accept-ranges"))
                assertEquals("no-store", txt.header("cache-control"))

                assertEquals(404, call("$base/d/9?t=$token").code)
                assertEquals(404, call("$base/d/abc?t=$token").code)
                assertEquals(404, call("$base/d/../../etc/passwd?t=$token").code)
                assertEquals(404, call("$base/d/0/extra?t=$token").code)

                // Unicode name: ASCII fallback + RFC 5987 UTF-8 name, PDF mime.
                val uni = call("$base/d/2?t=$token")
                assertEquals(200, uni.code)
                assertEquals(600, uni.body.size)
                assertTrue(uni.header("content-type").orEmpty().startsWith("application/pdf"))
                assertTrue(uni.header("content-disposition").orEmpty().contains("filename*=UTF-8''"))
                assertTrue(uni.header("content-disposition").orEmpty().contains("%26"))

                // HEAD returns headers only.
                val head = call("$base/d/1?t=$token", method = "HEAD")
                assertEquals(200, head.code)
                assertEquals("5000", head.header("content-length"))
                assertTrue(head.body.isEmpty())

                // Range requests.
                val part = call("$base/d/1?t=$token", extra = mapOf("Range" to "bytes=0-99"))
                assertEquals(206, part.code)
                assertEquals(100, part.body.size)
                assertEquals("bytes 0-99/5000", part.header("content-range"))
                assertEquals("100", part.header("content-length"))
                assertArrayEquals(binFile.readBytes().copyOfRange(0, 100), part.body)

                val open = call("$base/d/1?t=$token", extra = mapOf("Range" to "bytes=4990-"))
                assertEquals(206, open.code)
                assertEquals(10, open.body.size)
                assertEquals("bytes 4990-4999/5000", open.header("content-range"))
                assertArrayEquals(binFile.readBytes().copyOfRange(4990, 5000), open.body)

                val suffix = call("$base/d/1?t=$token", extra = mapOf("Range" to "bytes=-10"))
                assertEquals(206, suffix.code)
                assertArrayEquals(binFile.readBytes().copyOfRange(4990, 5000), suffix.body)
                assertEquals(10, suffix.body.size)

                val badRange = call("$base/d/1?t=$token", extra = mapOf("Range" to "bytes=200-100"))
                assertEquals(416, badRange.code)
                assertEquals("bytes */5000", badRange.header("content-range"))

                val empty = File(dir, "empty.txt").apply { writeText("") }
                val srv2 = P2pShareServer(listOf(SharedFile("empty.txt", empty))).start()
                try {
                    val t2 = tokenOf(srv2.shareUrl)
                    val r = call("http://127.0.0.1:${srv2.port}/d/0?t=$t2")
                    assertEquals(200, r.code)
                    assertEquals(0, r.body.size)
                } finally {
                    srv2.close()
                }
            } finally {
                srv.close()
            }
            // After close the server no longer accepts connections.
            val closed = runCatching { call("http://127.0.0.1:${srv.port}/?t=${tokenOf(srv.shareUrl)}") }.exceptionOrNull()
            assertNotNull("expected connection failure after close", closed)
            assertTrue(runCatching { P2pShareServer(emptyList()) }.exceptionOrNull() is IllegalArgumentException)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun whiteboardServerStoresStrokesValidatesInputAndClears() {
        val server = WhiteboardServer().start()
        try {
            val token = tokenOf(server.shareUrl)
            assertNotNull(token)
            assertTrue(server.shareUrl.startsWith("http://"))
            assertEquals(0, server.snapshot(0).version)
            assertTrue(server.snapshot(0).strokes.isEmpty())
            assertFalse(server.snapshot(0).reset)

            val s1 = server.addStroke(0xFFE53935.toInt(), 0.006f, "Asha", listOf(0.1f, 0.2f, 0.3f, 0.4f))
            assertNotNull(s1)
            assertEquals(1, s1!!.id)
            assertEquals("Asha", s1.author)
            assertEquals(0xFFE53935.toInt(), s1.color)
            // Width is clamped into the allowed relative range.
            val wide = server.addStroke(0xFF1E88E5.toInt(), 9f, "Ravi <admin>", listOf(0.5f, 0.5f, 0.6f, 0.6f, 0.7f, 0.5f))
            assertNotNull(wide)
            assertEquals(2, wide!!.id)
            assertEquals(0.05f, wide.width, 0.0001f)
            assertEquals("Ravi admin", wide.author)
            val thin = server.addStroke(0x0010B981, -3f, "   ", listOf(0f, 0.2f, 1f, 0.9f))
            assertNotNull(thin)
            assertEquals(3, thin!!.id)
            assertEquals(0.0006f, thin.width, 0.0001f)
            assertEquals("Guest", thin.author)
            assertEquals(0xFF10B981.toInt(), thin.color)
            assertEquals(listOf(0f, 0.2f, 1f, 0.9f), thin.points)

            // Invalid strokes are rejected.
            assertNull(server.addStroke(0xFF000000.toInt(), 0.01f, "A", listOf(0.1f, 0.2f)))
            assertNull(server.addStroke(0xFF000000.toInt(), 0.01f, "A", listOf(0.1f, 0.2f, 0.3f)))
            assertNull(server.addStroke(0xFF000000.toInt(), 0.01f, "A", listOf(0.1f, 0.2f, 0.3f, 1.5f)))
            assertNull(server.addStroke(0xFF000000.toInt(), 0.01f, "A", listOf(-0.5f, 0.2f, 0.3f, 0.4f)))
            assertNull(server.addStroke(0xFF000000.toInt(), 0.01f, "A", listOf(0.1f, Float.NaN, 0.3f, 0.4f)))
            assertNull(server.addStroke(0xFF000000.toInt(), 0.01f, "A", List(4002) { 0.5f }))

            val all = server.snapshot(0)
            assertEquals(3, all.version)
            assertEquals(0, all.clearVersion)
            assertFalse(all.reset)
            assertEquals(listOf(1, 2, 3), all.strokes.map { it.id })
            assertEquals(listOf(2, 3), server.snapshot(1).strokes.map { it.id })
            assertTrue(server.snapshot(3).strokes.isEmpty())

            server.clear()
            val afterClear = server.snapshot(2)
            assertTrue(afterClear.reset)
            assertEquals(4, afterClear.clearVersion)
            assertTrue(afterClear.strokes.isEmpty())
            val afterClearAt = server.snapshot(4)
            assertFalse(afterClearAt.reset)
            assertTrue(afterClearAt.strokes.isEmpty())

            val s5 = server.addStroke(0xFF111827.toInt(), 0.01f, "Asha", listOf(0.2f, 0.2f, 0.4f, 0.4f))
            assertEquals(5, s5!!.id)
            val since4 = server.snapshot(4)
            assertFalse(since4.reset)
            assertEquals(listOf(5), since4.strokes.map { it.id })
        } finally {
            server.close()
        }
    }

    @Test
    fun whiteboardClientTalksToServerEndToEnd() {
        val server = WhiteboardServer().start()
        try {
            val token = tokenOf(server.shareUrl)
            val local = "http://127.0.0.1:${server.port}/?t=$token"
            val ep = WhiteboardClient.endpoint(local)
            assertEquals("http://127.0.0.1:${server.port}", ep.base)
            assertEquals(token, ep.token)

            // Browser page is served (for other devices) and rejects bad tokens.
            val page = call("$local")
            assertEquals(200, page.code)
            assertTrue(page.text.contains("FreePdfTool Board"))
            assertEquals(403, call("http://127.0.0.1:${server.port}/?t=bad").code)
            assertEquals(403, call("http://127.0.0.1:${server.port}/state?t=bad").code)

            val initial = WhiteboardClient.fetchState(local, 0, 3000)
            assertEquals(0, initial.version)
            assertTrue(initial.strokes.isEmpty())
            assertFalse(initial.reset)

            val posted = WhiteboardClient.postStroke(local, 0xFF10B981.toInt(), 0.008f, "Asha", listOf(0.1f, 0.2f, 0.3f, 0.4f, 0.5f, 0.6f), 3000)
            assertNotNull(posted)
            assertEquals(1, posted!!.id)
            assertEquals(0xFF10B981.toInt(), posted.color)
            assertEquals(0.008f, posted.width, 0.00001f)
            assertEquals("Asha", posted.author)
            assertEquals(listOf(0.1f, 0.2f, 0.3f, 0.4f, 0.5f, 0.6f), posted.points)

            val second = WhiteboardClient.postStroke(local, 0xFFE53935.toInt(), 0.012f, "Ravi", listOf(0.9f, 0.9f, 0.8f, 0.8f), 3000)
            assertEquals(2, second!!.id)

            val both = WhiteboardClient.fetchState(local, 0, 3000)
            assertEquals(2, both.version)
            assertEquals(listOf(1, 2), both.strokes.map { it.id })
            assertEquals(0xFFE53935.toInt(), both.strokes[1].color)
            assertFalse(both.reset)

            val incremental = WhiteboardClient.fetchState(local, 1, 3000)
            assertEquals(listOf(2), incremental.strokes.map { it.id })
            assertFalse(incremental.reset)

            // Invalid stroke payload is rejected by the server with HTTP 400.
            val bad = runCatching { WhiteboardClient.postStroke(local, 0xFF000000.toInt(), 0.01f, "X", listOf(0.1f, 0.2f), 3000) }
            assertTrue(bad.exceptionOrNull() is IOException)

            WhiteboardClient.clear(local, 3000)
            // Two strokes (v2) + clear (v3, clearVersion 3); rejected draw did not bump the version.
            val stale = WhiteboardClient.fetchState(local, 1, 3000)
            assertTrue(stale.reset)
            assertEquals(3, stale.clearVersion)
            assertTrue(stale.strokes.isEmpty())
            val fresh = WhiteboardClient.fetchState(local, 3, 3000)
            assertFalse(fresh.reset)
            assertTrue(fresh.strokes.isEmpty())

            val third = WhiteboardClient.postStroke(local, 0xFF1E88E5.toInt(), 0.004f, "Meera", listOf(0.3f, 0.3f, 0.6f, 0.7f), 3000)
            assertEquals(4, third!!.id)
            val after = WhiteboardClient.fetchState(local, 3, 3000)
            assertFalse(after.reset)
            assertEquals(listOf(4), after.strokes.map { it.id })

            // Wrong token fails cleanly.
            val badToken = runCatching { WhiteboardClient.fetchState("http://127.0.0.1:${server.port}/?t=deadbeef", 0, 3000) }
            assertTrue(badToken.exceptionOrNull() is IOException)
        } finally {
            server.close()
        }
    }
}
