package CHAURE.FreePdfTool.tools

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/* ============================== Shared helpers ============================== */

object LanAddress {
    // Best guess for the address other devices on the same Wi-Fi / hotspot can reach.
    fun find(): String? {
        val candidates = ArrayList<Pair<Int, String>>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            for (nif in ifaces) {
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name.lowercase(Locale.ROOT)
                val isWifi = name.startsWith("wlan") || name.contains("wifi") || name.contains("wi-fi") || name.startsWith("ap") || name.contains("softap") || name.contains("swlan")
                val isCellular = name.startsWith("rmnet") || name.startsWith("ccmni") || name.contains("cell") || name.startsWith("pdp")
                if (isCellular) continue
                for (addr in nif.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        val prio = when {
                            isWifi && (name.startsWith("wlan") || name.contains("wifi") || name.contains("wi-fi")) -> 0
                            isWifi -> 1
                            name.startsWith("eth") -> 2
                            name.startsWith("rndis") || name.startsWith("usb") -> 3
                            name.startsWith("tun") || name.startsWith("wg") -> 8
                            else -> 5
                        }
                        candidates.add(prio to ip)
                    }
                }
            }
        }
        return candidates.minByOrNull { it.first }?.second
    }

    fun isPrivate(ip: String): Boolean = ip.startsWith("10.") || ip.startsWith("192.168.") || ip.startsWith("172.") || ip.startsWith("169.254.")
}

internal object HttpWire {

    class Request(val method: String, val target: String, val headers: Map<String, String>, val body: ByteArray)

    fun randomToken(bytes: Int = 8): String {
        val r = SecureRandom()
        val b = ByteArray(bytes)
        r.nextBytes(b)
        return b.joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xFF) }
    }

    fun readRequest(input: InputStream, maxHeaderBytes: Int = 32 * 1024, maxBodyBytes: Int = 256 * 1024): Request? {
        val head = ByteArrayOutputStream()
        var state = 0 // count of matched bytes in "\r\n\r\n"
        while (head.size() < maxHeaderBytes) {
            val c = input.read()
            if (c < 0) return null
            head.write(c)
            when {
                c == '\r'.code && (state == 0 || state == 2) -> state++
                c == '\n'.code && (state == 1 || state == 3) -> state++
                else -> state = if (c == '\r'.code) 1 else 0
            }
            if (state == 4) break
        }
        if (state != 4) return null
        val text = head.toString("ISO-8859-1")
        val lines = text.split("\r\n")
        if (lines.isEmpty()) return null
        val parts = lines[0].split(' ')
        if (parts.size < 2) return null
        val method = parts[0].uppercase(Locale.ROOT)
        val target = parts[1]
        val headers = HashMap<String, String>()
        for (li in 1 until lines.size) {
            val l = lines[li]
            val idx = l.indexOf(':')
            if (idx > 0) headers[l.substring(0, idx).trim().lowercase(Locale.ROOT)] = l.substring(idx + 1).trim()
        }
        val len = headers["content-length"]?.toIntOrNull() ?: 0
        if (len < 0 || len > maxBodyBytes) return null
        val body = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = input.read(body, off, len - off)
            if (n < 0) return null
            off += n
        }
        return Request(method, target, headers, body)
    }

    fun writeHead(out: OutputStream, code: Int, reason: String, headers: List<Pair<String, String>>, contentLength: Long?) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
        for ((k, v) in headers) sb.append(k).append(": ").append(v).append("\r\n")
        if (contentLength != null) sb.append("Content-Length: ").append(contentLength).append("\r\n")
        sb.append("Connection: close\r\n\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
    }

    fun sendBytes(out: OutputStream, code: Int, reason: String, contentType: String, body: ByteArray, extra: List<Pair<String, String>> = emptyList(), includeBody: Boolean = true) {
        val headers = ArrayList<Pair<String, String>>()
        headers.add("Content-Type" to contentType)
        headers.add("Cache-Control" to "no-store")
        headers.addAll(extra)
        writeHead(out, code, reason, headers, body.size.toLong())
        if (includeBody) out.write(body)
        out.flush()
    }

    fun sendText(out: OutputStream, code: Int, reason: String, text: String, includeBody: Boolean = true) {
        sendBytes(out, code, reason, "text/plain; charset=utf-8", text.toByteArray(Charsets.UTF_8), includeBody = includeBody)
    }

    fun sendJson(out: OutputStream, json: String, includeBody: Boolean = true) {
        sendBytes(out, 200, "OK", "application/json; charset=utf-8", json.toByteArray(Charsets.UTF_8), includeBody = includeBody)
    }

    fun sendHtml(out: OutputStream, html: String, includeBody: Boolean = true) {
        sendBytes(out, 200, "OK", "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8), includeBody = includeBody)
    }

    fun parseQuery(target: String): Pair<String, Map<String, String>> {
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "")
        val map = HashMap<String, String>()
        if (query.isNotEmpty()) {
            for (kv in query.split('&')) {
                if (kv.isEmpty()) continue
                val k = kv.substringBefore('=')
                val v = kv.substringAfter('=', "")
                map[runCatching { java.net.URLDecoder.decode(k, "UTF-8") }.getOrDefault(k)] =
                    runCatching { java.net.URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
            }
        }
        return path to map
    }
}

private fun randomQueryToken(t: String): String? = t

/* ============================== P2P Share (LAN HTTP) ============================== */

class SharedFile(val name: String, val file: File) {
    val size: Long get() = file.length()
}

// Tiny HTTP file server: serves only the explicitly shared files over the local
// network, protected by an unguessable session token. No directory browsing.
class P2pShareServer(files: List<SharedFile>) : Closeable {

    private val files: List<SharedFile> = files.toList()
    private val token = HttpWire.randomToken(8)
    private val server = ServerSocket(0, 16, InetAddress.getByName("0.0.0.0"))
    private val pool: ExecutorService = Executors.newFixedThreadPool(4) { r -> Thread(r, "fpt-share").apply { isDaemon = true } }
    @Volatile private var running = true
    private var acceptThread: Thread? = null

    val port: Int get() = server.localPort
    val host: String get() = LanAddress.find() ?: "127.0.0.1"
    val reachable: Boolean get() = LanAddress.find() != null
    val baseUrl: String get() = "http://$host:$port"
    val shareUrl: String get() = "$baseUrl/?t=$token"
    val sharedFiles: List<SharedFile> get() = files

    init {
        require(files.isNotEmpty()) { "No files selected to share" }
    }

    fun start(): P2pShareServer {
        acceptThread = Thread({
            while (running) {
                val sock = try { server.accept() } catch (t: Throwable) { if (running) continue else break }
                try { pool.execute { handle(sock) } } catch (t: Throwable) { runCatching { sock.close() } }
            }
        }, "fpt-share-accept").apply { isDaemon = true; start() }
        return this
    }

    override fun close() {
        running = false
        runCatching { server.close() }
        pool.shutdownNow()
    }

    private fun handle(sock: Socket) {
        try {
            sock.soTimeout = 8000
            val input = sock.getInputStream()
            val output = sock.getOutputStream()
            val req = HttpWire.readRequest(input) ?: return
            if (req.method != "GET" && req.method != "HEAD") {
                HttpWire.sendText(output, 405, "Method Not Allowed", "GET only", includeBody = req.method != "HEAD"); return
            }
            val includeBody = req.method == "GET"
            val (path, q) = HttpWire.parseQuery(req.target)
            if (path == "/favicon.ico") {
                HttpWire.writeHead(output, 204, "No Content", emptyList(), 0); return
            }
            if (q["t"] != token) {
                HttpWire.sendText(output, 403, "Forbidden", "This share link is missing or has expired. Scan the QR code again.", includeBody = includeBody)
                return
            }
            if (path == "/" || path == "/index.html") {
                HttpWire.sendHtml(output, listingHtml(), includeBody = includeBody)
                return
            }
            val m = Regex("^/d/(\\d+)/?$").find(path)
            if (m != null) {
                val idx = m.groupValues[1].toIntOrNull() ?: -1
                val sf = files.getOrNull(idx)
                if (sf == null || !sf.file.isFile) {
                    HttpWire.sendText(output, 404, "Not Found", "That file is no longer being shared", includeBody = includeBody)
                    return
                }
                serveFile(output, sf, req, includeBody)
                return
            }
            HttpWire.sendText(output, 404, "Not Found", "Not found", includeBody = includeBody)
        } catch (_: Throwable) {
        } finally {
            runCatching { sock.close() }
        }
    }

    private fun serveFile(output: OutputStream, sf: SharedFile, req: HttpWire.Request, includeBody: Boolean) {
        val total = sf.file.length()
        val mime = ToolFiles.mimeFor(sf.name)
        val asciiName = sf.name.map { c -> if (c.code in 32..126 && c != '"' && c != '\\') c else '_' }.joinToString("")
        val utfName = URLEncoder.encode(sf.name, "UTF-8").replace("+", "%20")
        val disposition = "attachment; filename=\"$asciiName\"; filename*=UTF-8''$utfName"
        val baseHeaders = arrayListOf(
            "Content-Type" to mime,
            "Content-Disposition" to disposition,
            "Accept-Ranges" to "bytes",
            "Cache-Control" to "no-store",
        )
        val range = req.headers["range"]
        var start = 0L
        var end = total - 1
        var partial = false
        if (range != null && range.startsWith("bytes=")) {
            val spec = range.removePrefix("bytes=").substringBefore(',')
            val a = spec.substringBefore('-').trim()
            val b = spec.substringAfter('-', "").trim()
            val s = if (a.isEmpty()) -1L else a.toLongOrNull() ?: -1L
            val e = if (b.isEmpty()) -1L else b.toLongOrNull() ?: -1L
            if (a.isEmpty() && e > 0) {
                start = (total - e).coerceAtLeast(0); end = total - 1; partial = true
            } else if (s >= 0 && s < total) {
                start = s
                end = if (e in 0 until total) minOf(e, total - 1) else total - 1
                partial = true
            }
            if (partial && end < start) {
                val h = baseHeaders + ("Content-Range" to "bytes */$total")
                HttpWire.writeHead(output, 416, "Range Not Satisfiable", h, 0); return
            }
        }
        if (total == 0L) {
            HttpWire.writeHead(output, 200, "OK", baseHeaders, 0); return
        }
        val len = end - start + 1
        val headers = ArrayList(baseHeaders)
        if (partial) headers.add("Content-Range" to "bytes $start-$end/$total")
        HttpWire.writeHead(output, if (partial) 206 else 200, if (partial) "Partial Content" else "OK", headers, len)
        if (!includeBody) return
        FileInputStream(sf.file).use { fis ->
            var skipped = 0L
            while (skipped < start) {
                val n = fis.skip(start - skipped)
                if (n <= 0) break
                skipped += n
            }
            val buf = ByteArray(64 * 1024)
            var remaining = len
            while (remaining > 0) {
                val n = fis.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                if (n < 0) break
                output.write(buf, 0, n)
                remaining -= n
            }
            output.flush()
        }
    }

    private fun listingHtml(): String {
        val sb = StringBuilder()
        sb.append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
        sb.append("<title>FreePdfTool · Shared files</title><style>")
        sb.append("*{box-sizing:border-box}body{margin:0;font-family:-apple-system,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;background:#0f172a;color:#e2e8f0;min-height:100vh}")
        sb.append(".wrap{max-width:640px;margin:0 auto;padding:28px 18px}.brand{display:flex;align-items:center;gap:10px;margin-bottom:22px}")
        sb.append(".logo{width:38px;height:38px;border-radius:10px;background:linear-gradient(135deg,#3b82f6,#6366f1 55%,#8b5cf6);display:flex;align-items:center;justify-content:center;font-weight:800;font-size:10px;letter-spacing:.3px;color:#fff}")
        sb.append("h1{font-size:20px;margin:0 0 4px}p.sub{margin:0;color:#94a3b8;font-size:13.5px}")
        sb.append(".card{background:#1e293b;border:1px solid #334155;border-radius:14px;padding:14px 16px;margin-top:12px;display:flex;align-items:center;gap:12px;text-decoration:none;color:inherit}")
        sb.append(".card:active{background:#273549}.ext{flex:none;width:42px;height:42px;border-radius:10px;background:#312e81;color:#c7d2fe;display:flex;align-items:center;justify-content:center;font-weight:700;font-size:11px;text-transform:uppercase}")
        sb.append(".name{font-weight:600;font-size:14.5px;word-break:break-word}.meta{color:#94a3b8;font-size:12.5px;margin-top:2px}.dl{margin-left:auto;flex:none;background:#4f46e5;color:#fff;border-radius:9px;padding:8px 12px;font-size:13px;font-weight:600}")
        sb.append(".note{margin-top:18px;font-size:12px;color:#64748b;line-height:1.5}</style></head><body><div class=\"wrap\">")
        sb.append("<div class=\"brand\"><div class=\"logo\">PDF</div><div><h1>FreePdfTool · Shared files</h1><p class=\"sub\">${files.size} file(s) shared on this local network</p></div></div>")
        for ((i, f) in files.withIndex()) {
            val ext = f.name.substringAfterLast('.', "file").take(4).ifBlank { "file" }
            sb.append("<a class=\"card\" href=\"/d/$i?t=$token\"><span class=\"ext\">").append(HtmlBlocks.htmlEscape(ext)).append("</span>")
            sb.append("<span><span class=\"name\">").append(HtmlBlocks.htmlEscape(f.name)).append("</span><br><span class=\"meta\">").append(humanSize(f.size)).append("</span></span>")
            sb.append("<span class=\"dl\">Download</span></a>")
        }
        sb.append("<p class=\"note\">Files are sent directly from the other device over Wi-Fi — nothing is uploaded to the internet. Keep the FreePdfTool sharing screen open until the download finishes. Anyone on this network with the QR link can download these files.</p>")
        sb.append("</div></body></html>")
        return sb.toString()
    }

    private fun humanSize(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024 * 1024))
        bytes >= 1024L * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
        bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

/* ============================== Collaborative Whiteboard ============================== */

data class WbStroke(
    val id: Int,
    val color: Int,        // ARGB
    val width: Float,      // relative to min(canvas width, height)
    val author: String,
    val points: List<Float>, // normalized x,y pairs (0..1)
)

data class WbState(
    val version: Int,
    val clearVersion: Int,
    val strokes: List<WbStroke>,
    val reset: Boolean = false,
)

class WhiteboardServer : Closeable {

    private val token = HttpWire.randomToken(8)
    private val server = ServerSocket(0, 32, InetAddress.getByName("0.0.0.0"))
    private val pool: ExecutorService = Executors.newFixedThreadPool(6) { r -> Thread(r, "fpt-board").apply { isDaemon = true } }
    private val lock = Any()
    private val strokes = ArrayList<WbStroke>()
    private var version = 0
    private var clearVersion = 0
    @Volatile private var running = true
    private val viewers = AtomicInteger(0)

    val port: Int get() = server.localPort
    val host: String get() = LanAddress.find() ?: "127.0.0.1"
    val reachable: Boolean get() = LanAddress.find() != null
    val baseUrl: String get() = "http://$host:$port"
    val shareUrl: String get() = "$baseUrl/?t=$token"

    fun start(): WhiteboardServer {
        Thread({
            while (running) {
                val sock = try { server.accept() } catch (t: Throwable) { if (running) continue else break }
                try { pool.execute { handle(sock) } } catch (t: Throwable) { runCatching { sock.close() } }
            }
        }, "fpt-board-accept").apply { isDaemon = true; start() }
        return this
    }

    override fun close() {
        running = false
        runCatching { server.close() }
        pool.shutdownNow()
    }

    fun snapshot(since: Int): WbState = synchronized(lock) {
        val reset = since < clearVersion
        val list = if (reset) strokes.toList() else strokes.filter { it.id > since }
        WbState(version, clearVersion, list, reset)
    }

    // Returns the new stroke (id > 0) or null when the input is invalid.
    fun addStroke(color: Int, width: Float, author: String, points: List<Float>): WbStroke? {
        if (points.size < 4 || points.size > 4000 || points.size % 2 != 0) return null
        if (points.any { it.isNaN() || it < -0.02f || it > 1.02f }) return null
        val w = width.takeIf { it.isFinite() }?.coerceIn(0.0006f, 0.05f) ?: 0.005f
        val a = sanitizeAuthor(author)
        val clipped = points.map { it.coerceIn(0f, 1f) }
        synchronized(lock) {
            val s = WbStroke(++version, color or (0xFF shl 24), w, a, clipped)
            strokes.add(s)
            if (strokes.size > 4000) strokes.subList(0, strokes.size - 4000).clear()
            return s
        }
    }

    fun clear() {
        synchronized(lock) {
            strokes.clear()
            clearVersion = ++version
        }
    }

    private fun sanitizeAuthor(author: String): String {
        val clean = author.trim().filter { it.isLetterOrDigit() || it == ' ' || it == '_' || it == '-' || it == '.' }.take(18).trim()
        return clean.ifBlank { "Guest" }
    }

    private fun hexColor(argb: Int): String = String.format(Locale.US, "#%06X", argb and 0xFFFFFF)

    private fun strokeJson(s: WbStroke): String {
        val sb = StringBuilder(96 + s.points.size * 8)
        sb.append("{\"i\":").append(s.id).append(",\"c\":\"").append(hexColor(s.color)).append("\",\"w\":")
            .append(String.format(Locale.US, "%.5f", s.width)).append(",\"a\":\"").append(HtmlBlocks.htmlEscape(s.author)).append("\",\"p\":[")
        for ((i, p) in s.points.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append(String.format(Locale.US, "%.3f", p))
        }
        sb.append("]}")
        return sb.toString()
    }

    private fun stateJson(st: WbState): String {
        val sb = StringBuilder()
        sb.append("{\"v\":").append(st.version).append(",\"clear\":").append(st.clearVersion).append(",\"reset\":").append(st.reset).append(",\"strokes\":[")
        for ((i, s) in st.strokes.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append(strokeJson(s))
        }
        sb.append("]}")
        return sb.toString()
    }

    private fun handle(sock: Socket) {
        try {
            sock.soTimeout = 8000
            val input = sock.getInputStream()
            val output = sock.getOutputStream()
            val req = HttpWire.readRequest(input) ?: return
            if (req.method != "GET" && req.method != "HEAD" && req.method != "POST") {
                HttpWire.sendText(output, 405, "Method Not Allowed", "Method not allowed"); return
            }
            val (path, q) = HttpWire.parseQuery(req.target)
            if (path == "/favicon.ico") { HttpWire.writeHead(output, 204, "No Content", emptyList(), 0); return }
            if (q["t"] != token) {
                HttpWire.sendText(output, 403, "Forbidden", "Invalid or expired whiteboard link. Scan the QR code again."); return
            }
            when {
                path == "/" || path == "/index.html" -> {
                    HttpWire.sendHtml(output, boardHtml(), includeBody = req.method != "HEAD")
                }
                path == "/state" -> {
                    val since = q["since"]?.toIntOrNull() ?: 0
                    HttpWire.sendJson(output, stateJson(snapshot(since)), includeBody = req.method != "HEAD")
                }
                path == "/draw" && req.method == "POST" -> {
                    val added = parseDraw(req.body)
                    if (added == null) HttpWire.sendText(output, 400, "Bad Request", "Invalid stroke")
                    else HttpWire.sendJson(output, strokeJson(added))
                }
                path == "/clear" && req.method == "POST" -> {
                    clear()
                    HttpWire.sendJson(output, "{\"ok\":true,\"v\":${snapshot(Int.MAX_VALUE).version}}")
                }
                else -> HttpWire.sendText(output, 404, "Not Found", "Not found")
            }
        } catch (_: Throwable) {
        } finally {
            runCatching { sock.close() }
        }
    }

    internal fun parseDraw(body: ByteArray): WbStroke? {
        if (body.isEmpty() || body.size > 96 * 1024) return null
        val text = String(body, Charsets.UTF_8)
        val colorHex = Regex("\"c\"\\s*:\\s*\"#?([0-9a-fA-F]{6})\"").find(text)?.groupValues?.get(1) ?: return null
        val width = Regex("\"w\"\\s*:\\s*([0-9.eE+-]+)").find(text)?.groupValues?.get(1)?.toFloatOrNull() ?: 0.005f
        val author = Regex("\"a\"\\s*:\\s*\"([^\"]{0,40})\"").find(text)?.groupValues?.get(1) ?: "Guest"
        val ptsRaw = Regex("\"p\"\\s*:\\s*\\[([^\\]]*)\\]").find(text)?.groupValues?.get(1) ?: return null
        if (ptsRaw.length > 80_000) return null
        val nums = ptsRaw.split(',').mapNotNull { it.trim().toFloatOrNull() }
        if (nums.size < 4 || nums.size % 2 != 0) return null
        val color = (0xFF shl 24) or colorHex.toInt(16)
        return addStroke(color, width, author, nums)
    }

    private fun boardHtml(): String {
        val sb = StringBuilder()
        sb.append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">")
        sb.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no\">")
        sb.append("<title>FreePdfTool · Whiteboard</title><style>")
        sb.append("*{box-sizing:border-box}html,body{margin:0;height:100%;overflow:hidden;font-family:-apple-system,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;background:#f8fafc;color:#0f172a}")
        sb.append("body{display:flex;flex-direction:column}#bar{flex:none;display:flex;align-items:center;gap:8px;padding:8px 10px;background:#0f172a;color:#e2e8f0;flex-wrap:wrap}")
        sb.append("#bar .brand{font-weight:700;font-size:13px;background:linear-gradient(135deg,#3b82f6,#6366f1 55%,#8b5cf6);-webkit-background-clip:text;background-clip:text;color:transparent;margin-right:4px}")
        sb.append(".sw{width:26px;height:26px;border-radius:50%;border:2px solid #334155;cursor:pointer;padding:0}.sw.on{border-color:#fff;transform:scale(1.12)}")
        sb.append("label{font-size:12px;color:#94a3b8;display:flex;align-items:center;gap:6px}input[type=range]{width:86px}input[type=text]{width:86px;background:#1e293b;border:1px solid #334155;color:#e2e8f0;border-radius:8px;padding:6px 8px;font-size:12px}")
        sb.append("button.act{background:#334155;color:#e2e8f0;border:none;border-radius:8px;padding:7px 11px;font-size:12px;cursor:pointer}button.act.danger{background:#7f1d1d;color:#fecaca}")
        sb.append("#st{margin-left:auto;font-size:12px;color:#94a3b8}#wrap{flex:1;position:relative;min-height:0}canvas{position:absolute;inset:0;width:100%;height:100%;touch-action:none;cursor:crosshair;background:#fff}")
        sb.append("@media(max-width:640px){#bar{gap:6px;padding:6px 8px}#bar .brand{display:none}#st{width:100%;margin-left:0;order:9}input[type=text]{width:70px}input[type=range]{width:64px}}</style></head><body>")
        sb.append("<div id=\"bar\"><span class=\"brand\">FreePdfTool Board</span>")
        val colors = listOf("#111827", "#ef4444", "#f59e0b", "#10b981", "#3b82f6", "#8b5cf6", "#ec4899")
        for ((i, c) in colors.withIndex()) sb.append("<button class=\"sw").append(if (i == 0) " on" else "").append("\" data-c=\"").append(c).append("\" style=\"background:").append(c).append("\"></button>")
        sb.append("<label>Size <input id=\"wid\" type=\"range\" min=\"1\" max=\"16\" value=\"5\"></label>")
        sb.append("<label>Name <input id=\"nm\" type=\"text\" maxlength=\"18\" value=\"Guest\" autocomplete=\"off\"></label>")
        sb.append("<button id=\"undo\" class=\"act\" title=\"Erase my last stroke\">Erase mine</button>")
        sb.append("<button id=\"clr\" class=\"act danger\">Clear board</button>")
        sb.append("<span id=\"st\">Connecting…</span></div>")
        sb.append("<div id=\"wrap\"><canvas id=\"c\"></canvas></div><script>")
        sb.append("const T='").append(token).append("';")
        sb.append("""
const cv=document.getElementById('c'),ctx=cv.getContext('2d'),stEl=document.getElementById('st'),nm=document.getElementById('nm');
let W=0,H=0,seen=0,seenClear=-1,strokes=[],cur=null,curColor='#111827',curWidth=5,sending=false;
try{const saved=localStorage.getItem('fpt_wb_name');if(saved)nm.value=saved;}catch(e){}
nm.addEventListener('change',()=>{try{localStorage.setItem('fpt_wb_name',nm.value);}catch(e){}});
function author(){let v=(nm.value||'Guest').trim().slice(0,18);return v||'Guest';}
function resize(){const dpr=window.devicePixelRatio||1;W=cv.clientWidth;H=cv.clientHeight;cv.width=Math.max(1,Math.floor(W*dpr));cv.height=Math.max(1,Math.floor(H*dpr));ctx.setTransform(dpr,0,0,dpr,0,0);redraw();}
function relWidth(w){return Math.max(1,w*Math.min(W,H));}
function drawStroke(s){const p=s.p;if(!p||p.length<4)return;ctx.strokeStyle=s.c;ctx.lineWidth=relWidth(s.w);ctx.lineCap='round';ctx.lineJoin='round';ctx.beginPath();ctx.moveTo(p[0]*W,p[1]*H);for(let i=2;i+1<p.length;i+=2){ctx.lineTo(p[i]*W,p[i+1]*H);}if(p.length===4){ctx.lineTo(p[2]*W+0.01,p[3]*H+0.01);}ctx.stroke();}
function redraw(){ctx.fillStyle='#ffffff';ctx.fillRect(0,0,W,H);for(const s of strokes)drawStroke(s);if(cur)drawStroke(cur);}
function apply(j){if(j.clear>seenClear){const had=seenClear>=0;seenClear=j.clear;strokes=[];seen=0;for(const s of j.strokes){strokes.push(s);if(s.i>seen)seen=s.i;}seen=Math.max(seen,j.v);redraw();return;}let added=0;for(const s of j.strokes){if(s.i>seen){strokes.push(s);seen=s.i;added++;}}if(added>0){ctx.fillStyle='#ffffff';ctx.fillRect(0,0,W,H);for(const s of strokes)drawStroke(s);}}
async function poll(){try{const r=await fetch('state?t='+T+'&since='+seen,{cache:'no-store'});if(!r.ok)throw new Error('x');const j=await r.json();apply(j);stEl.textContent='Live · '+strokes.length+' stroke'+(strokes.length===1?'':'s');}catch(e){stEl.textContent='Reconnecting…';}}
function pos(e){const r=cv.getBoundingClientRect();return [(e.clientX-r.left)/Math.max(1,r.width),(e.clientY-r.top)/Math.max(1,r.height)];}
function clamp(v){return Math.max(0,Math.min(1,v));}
cv.addEventListener('pointerdown',e=>{if(e.button!==undefined&&e.button!==0)return;cv.setPointerCapture(e.pointerId);const q=pos(e);cur={i:-1,c:curColor,w:curWidth/160,a:author(),p:[clamp(q[0]),clamp(q[1])]};e.preventDefault();});
cv.addEventListener('pointermove',e=>{if(!cur)return;const q=pos(e);const x=clamp(q[0]),y=clamp(q[1]);const n=cur.p.length;if(Math.hypot(x-cur.p[n-2],y-cur.p[n-1])<0.003)return;const seg={c:cur.c,w:cur.w,p:[cur.p[n-2],cur.p[n-1],x,y]};ctx.strokeStyle=seg.c;ctx.lineWidth=relWidth(seg.w);ctx.lineCap='round';ctx.lineJoin='round';ctx.beginPath();ctx.moveTo(seg.p[0]*W,seg.p[1]*H);ctx.lineTo(seg.p[2]*W,seg.p[3]*H);ctx.stroke();cur.p.push(x,y);e.preventDefault();});
function endStroke(e){if(!cur)return;const s=cur;cur=null;if(s.p.length<4){s.p.push(s.p[0]+0.001,s.p[1]+0.001);}strokes.push(s);const body=JSON.stringify({c:s.c,w:s.w,a:s.a,p:s.p.map(v=>Math.round(v*10000)/10000)});fetch('draw?t='+T,{method:'POST',headers:{'Content-Type':'text/plain'},body:body}).catch(()=>{});if(e)e.preventDefault();}
cv.addEventListener('pointerup',endStroke);cv.addEventListener('pointercancel',endStroke);cv.addEventListener('pointerleave',e=>{if(cur&&e.buttons===0)endStroke(e);});
document.querySelectorAll('.sw').forEach(b=>{b.addEventListener('click',()=>{document.querySelectorAll('.sw').forEach(x=>x.classList.remove('on'));b.classList.add('on');curColor=b.getAttribute('data-c');});});
document.getElementById('wid').addEventListener('input',e=>{curWidth=parseInt(e.target.value,10)||5;});
document.getElementById('clr').addEventListener('click',()=>{if(confirm('Clear the whiteboard for everyone?')){fetch('clear?t='+T,{method:'POST'}).then(()=>poll()).catch(()=>{});}});
document.getElementById('undo').addEventListener('click',()=>{/* local erase of my strokes is visual only; board is synced */stEl.textContent='Use Clear board to remove strokes for everyone';});
window.addEventListener('resize',resize);resize();poll();setInterval(poll,650);
""".trimIndent())
        sb.append("</script></body></html>")
        return sb.toString()
    }
}

// App-side client for the whiteboard server (also used by JVM tests).
object WhiteboardClient {

    data class Endpoint(val base: String, val token: String)

    fun endpoint(shareUrl: String): Endpoint {
        val u = URL(shareUrl)
        val token = Regex("[?&]t=([0-9a-fA-F]+)").find(shareUrl)?.groupValues?.get(1) ?: ""
        val portPart = if (u.port > 0) ":${u.port}" else ""
        return Endpoint("${u.protocol}://${u.host}$portPart", token)
    }

    private fun request(url: String, method: String, body: ByteArray?, timeoutMs: Int, maxBytes: Int = 3 * 1024 * 1024): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.useCaches = false
        conn.instanceFollowRedirects = false
        try {
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "text/plain; charset=utf-8")
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.errorStream?.close()
                throw IOException("Whiteboard server returned HTTP $code")
            }
            conn.inputStream.use { input ->
                val bos = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw IOException("Whiteboard response too large")
                    bos.write(buf, 0, n)
                }
                return bos.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun parseStrokes(text: String): List<WbStroke> {
        val out = ArrayList<WbStroke>()
        val re = Regex("\\{\"i\":(\\d+),\"c\":\"#([0-9a-fA-F]{6})\",\"w\":([0-9.]+),\"a\":\"([^\"]*)\",\"p\":\\[([^\\]]*)\\]\\}")
        for (m in re.findAll(text)) {
            val id = m.groupValues[1].toIntOrNull() ?: continue
            val color = (0xFF shl 24) or (m.groupValues[2].toIntOrNull(16) ?: 0)
            val w = m.groupValues[3].toFloatOrNull() ?: 0.005f
            val a = m.groupValues[4]
            val pts = m.groupValues[5].split(',').mapNotNull { it.trim().toFloatOrNull() }
            if (pts.size >= 2) out.add(WbStroke(id, color, w, a, pts))
        }
        return out
    }

    fun fetchState(shareUrl: String, since: Int, timeoutMs: Int = 4000): WbState {
        val ep = endpoint(shareUrl)
        val bytes = request("${ep.base}/state?t=${ep.token}&since=$since", "GET", null, timeoutMs)
        val text = String(bytes, Charsets.UTF_8)
        val v = Regex("\"v\":(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val clear = Regex("\"clear\":(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val reset = text.contains("\"reset\":true")
        return WbState(v, clear, parseStrokes(text), reset)
    }

    fun postStroke(shareUrl: String, color: Int, width: Float, author: String, points: List<Float>, timeoutMs: Int = 5000): WbStroke? {
        val ep = endpoint(shareUrl)
        val hex = String.format(Locale.US, "#%06X", color and 0xFFFFFF)
        val safeAuthor = author.filter { it.isLetterOrDigit() || it == ' ' || it == '_' || it == '-' || it == '.' }.take(18).ifBlank { "Guest" }
        val sb = StringBuilder()
        sb.append("{\"c\":\"").append(hex).append("\",\"w\":").append(String.format(Locale.US, "%.5f", width.coerceIn(0.0006f, 0.05f)))
            .append(",\"a\":\"").append(safeAuthor).append("\",\"p\":[")
        for ((i, p) in points.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append(String.format(Locale.US, "%.4f", p.coerceIn(0f, 1f)))
        }
        sb.append("]}")
        val bytes = request("${ep.base}/draw?t=${ep.token}", "POST", sb.toString().toByteArray(Charsets.UTF_8), timeoutMs)
        return parseStrokes(String(bytes, Charsets.UTF_8)).firstOrNull()
    }

    fun clear(shareUrl: String, timeoutMs: Int = 5000) {
        val ep = endpoint(shareUrl)
        request("${ep.base}/clear?t=${ep.token}", "POST", ByteArray(0), timeoutMs)
    }
}
