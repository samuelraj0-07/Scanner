package com.example.usb

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.nio.charset.StandardCharsets

interface UsbBulkTransport {
    fun write(data: ByteArray, timeoutMs: Int): Int
    fun read(buffer: ByteArray, timeoutMs: Int): Int
}

data class HttpUsbResponse(
    val statusCode: Int,
    val reasonPhrase: String,
    val headers: Map<String, String>,
    val body: ByteArray,
) {
    val isSuccess: Boolean get() = statusCode in 200..299
    fun bodyAsUtf8(): String = String(body, StandardCharsets.UTF_8)
}

/**
 * Pure Kotlin implementation of HP LEDM (Lightweight Device Messaging) HTTP/1.1-over-USB-bulk
 * used by the HP Deskjet 1050 (J410, scan-type=7 in HPLIP) and compatible J410/J510/J610 units.
 */
class HpLedmProtocol(
    private val transport: UsbBulkTransport,
    private val logger: (LogLevel, String) -> Unit,
) {

    fun checkStatus(): String {
        val response = executeRequest("GET", "/Scan/Status", null, timeoutMs = 4000)
        if (!response.isSuccess) {
            throw LedmException("GET /Scan/Status failed: HTTP ${response.statusCode} ${response.reasonPhrase}")
        }
        return parseSimpleTag(response.bodyAsUtf8(), listOf("ScannerState", "State")) ?: "Idle"
    }

    fun fetchCapabilities(ieee1284Id: String, fallbackModel: String): ScannerCapabilities {
        val parsedModel = parseIeee1284Field(ieee1284Id, "MDL")
            ?: parseIeee1284Field(ieee1284Id, "DES")
            ?: fallbackModel

        var maxW = HpUsbConstants.DEFAULT_MAX_WIDTH_INCHES
        var maxH = HpUsbConstants.DEFAULT_MAX_HEIGHT_INCHES
        val dpis = linkedSetOf<Int>()
        var firmware = "Unknown"
        var rawStatus = "Unknown"

        runCatching {
            val statusResp = executeRequest("GET", "/Scan/Status", null, timeoutMs = 3500)
            if (statusResp.isSuccess) {
                rawStatus = parseSimpleTag(statusResp.bodyAsUtf8(), listOf("ScannerState", "State")) ?: "Idle"
            }
        }.onFailure {
            logger(LogLevel.WARN, "Status query skipped: ${it.message}")
        }

        val capsResp = runCatching {
            executeRequest("GET", "/Scan/ScanCaps", null, timeoutMs = 5000)
        }.getOrNull()

        if (capsResp != null && capsResp.isSuccess) {
            val xml = capsResp.bodyAsUtf8()
            runCatching {
                val parser = Xml.newPullParser()
                parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
                parser.setInput(StringReader(xml))
                var currentTag = ""
                var eventType = parser.eventType
                while (eventType != XmlPullParser.END_DOCUMENT) {
                    when (eventType) {
                        XmlPullParser.START_TAG -> currentTag = parser.name ?: ""
                        XmlPullParser.TEXT -> {
                            val text = parser.text?.trim().orEmpty()
                            if (text.isNotEmpty()) {
                                when (currentTag) {
                                    "MaxWidth" -> text.toIntOrNull()?.let {
                                        if (it in 500..6000) maxW = it / HpUsbConstants.LEDM_COORD_UNITS_PER_INCH
                                    }
                                    "MaxHeight" -> text.toIntOrNull()?.let {
                                        if (it in 500..8000) maxH = it / HpUsbConstants.LEDM_COORD_UNITS_PER_INCH
                                    }
                                    "XResolution", "Resolution" -> text.toIntOrNull()?.let {
                                        if (it in listOf(75, 100, 150, 200, 300, 600, 1200)) dpis.add(it)
                                    }
                                    "Revision", "Version" -> if (firmware == "Unknown") firmware = text
                                }
                            }
                        }
                        XmlPullParser.END_TAG -> currentTag = ""
                    }
                    eventType = parser.next()
                }
            }.onFailure {
                logger(LogLevel.WARN, "Partial ScanCaps parse error: ${it.message}")
            }
        } else {
            logger(LogLevel.WARN, "ScanCaps unavailable — using HP Deskjet 1050 J410 flatbed defaults.")
        }

        val resolvedDpis = if (dpis.isEmpty()) listOf(75, 150, 200, 300, 600, 1200) else dpis.sorted()
        return ScannerCapabilities(
            modelName = parsedModel,
            protocolLabel = "HP-LEDM-SCAN (HTTP/USB)",
            maxWidthInches = maxW,
            maxHeightInches = maxH,
            supportedDpis = resolvedDpis,
            supportsColor = true,
            supportsGrayscale = true,
            rawStatus = rawStatus,
            firmwareVersion = firmware,
            ieee1284Id = ieee1284Id,
        )
    }

    fun startScanJob(settings: ScanSettings, capabilities: ScannerCapabilities): String {
        val rect = settings.cropRect.toLedmCoords(
            capabilities.maxWidthInches,
            capabilities.maxHeightInches,
        )
        val xmlPayload = buildScanSettingsXml(settings, rect)
        logger(LogLevel.TX, "POST /Scan/Jobs (${settings.dpi} DPI, ${settings.colorMode.ledmColorSpace}, ${rect.width}x${rect.height})")

        val response = executeRequest(
            method = "POST",
            path = "/Scan/Jobs",
            body = xmlPayload.toByteArray(StandardCharsets.UTF_8),
            contentType = "text/xml",
            timeoutMs = 10_000,
        )
        if (!response.isSuccess && response.statusCode != 201) {
            throw LedmException("Failed to start scan job: HTTP ${response.statusCode} ${response.reasonPhrase}")
        }

        val location = response.headers["location"]
            ?: parseSimpleTag(response.bodyAsUtf8(), listOf("JobUrl", "JobURI"))
            ?: throw LedmException("Scanner accepted POST /Scan/Jobs but omitted Location header")

        val normalizedPath = if (location.startsWith("http://") || location.startsWith("https://")) {
            val idx = location.indexOf('/', startIndex = location.indexOf("://") + 3)
            if (idx >= 0) location.substring(idx) else location
        } else location

        logger(LogLevel.RX, "Job created at $normalizedPath")
        return normalizedPath
    }

    fun pollForBinaryUrl(jobPath: String, isCancelled: () -> Boolean): String {
        var attempts = 0
        while (attempts < 40 && !isCancelled()) {
            attempts++
            val resp = executeRequest("GET", jobPath, null, timeoutMs = 5000)
            if (!resp.isSuccess) {
                throw LedmException("Job poll failed: HTTP ${resp.statusCode}")
            }
            val xml = resp.bodyAsUtf8()
            val binaryUrl = parseSimpleTag(xml, listOf("BinaryURL", "BinaryUrl"))
            val jobState = parseSimpleTag(xml, listOf("JobState", "State")) ?: "Unknown"
            logger(LogLevel.RX, "Job state: $jobState" + if (binaryUrl != null) " -> $binaryUrl" else "")

            if (jobState.equals("Canceled", ignoreCase = true) || jobState.equals("Aborted", ignoreCase = true)) {
                throw LedmException("Scanner job ended with state: $jobState")
            }
            if (!binaryUrl.isNullOrBlank()) {
                return if (binaryUrl.startsWith("/")) binaryUrl else "/$binaryUrl"
            }
            Thread.sleep(350)
        }
        if (isCancelled()) {
            throw LedmException("Scan cancelled by user")
        }
        throw LedmException("Timed out waiting for scanner image stream URL")
    }

    fun downloadBinaryImage(
        binaryPath: String,
        isCancelled: () -> Boolean,
        onProgress: (Float, Long) -> Unit,
    ): ByteArray {
        logger(LogLevel.TX, "GET $binaryPath (streaming scan data)")
        val response = executeRequest(
            method = "GET",
            path = binaryPath,
            body = null,
            timeoutMs = 25_000,
            isCancelled = isCancelled,
            onStreamProgress = onProgress,
        )
        if (!response.isSuccess) {
            throw LedmException("Image stream failed: HTTP ${response.statusCode} ${response.reasonPhrase}")
        }
        if (response.body.isEmpty()) {
            throw LedmException("Scanner returned an empty image stream")
        }
        logger(LogLevel.RX, "Received ${response.body.size} bytes from scanner")
        return response.body
    }

    fun cancelJob(jobPath: String) {
        val cancelXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <j:Job xmlns:j="http://www.hp.com/schemas/imaging/con/ledm/jobs/2009/04/30">
                <j:JobState>Canceled</j:JobState>
            </j:Job>
        """.trimIndent()
        runCatching {
            executeRequest("PUT", jobPath, cancelXml.toByteArray(StandardCharsets.UTF_8), "text/xml", timeoutMs = 3000)
            logger(LogLevel.TX, "PUT $jobPath -> Canceled")
        }
    }

    private fun buildScanSettingsXml(settings: ScanSettings, rect: LedmRect): String {
        val qFactor = settings.jpegQuality.coerceIn(30, 100)
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <scan:ScanSettings xmlns:scan="http://www.hp.com/schemas/imaging/con/cnx/scan/2008/08/19"
                               xmlns:pwg="http://www.pwg.org/schemas/2010/12/sm">
                <scan:XResolution>${settings.dpi}</scan:XResolution>
                <scan:YResolution>${settings.dpi}</scan:YResolution>
                <scan:XStart>${rect.xOffset}</scan:XStart>
                <scan:YStart>${rect.yOffset}</scan:YStart>
                <scan:Width>${rect.width}</scan:Width>
                <scan:Height>${rect.height}</scan:Height>
                <scan:Format>Jpeg</scan:Format>
                <scan:CompressionQFactor>$qFactor</scan:CompressionQFactor>
                <scan:ColorSpace>${settings.colorMode.ledmColorSpace}</scan:ColorSpace>
                <scan:BitDepth>${settings.colorMode.bitDepth}</scan:BitDepth>
                <scan:InputSource>Platen</scan:InputSource>
                <scan:GrayRendering>NTSC</scan:GrayRendering>
                <scan:ToneMap>
                    <scan:Gamma>1000</scan:Gamma>
                    <scan:Brightness>1000</scan:Brightness>
                    <scan:Contrast>1000</scan:Contrast>
                    <scan:Highlite>179</scan:Highlite>
                    <scan:Shadow>25</scan:Shadow>
                </scan:ToneMap>
                <scan:SharpeningLevel>128</scan:SharpeningLevel>
                <scan:NoiseRemoval>0</scan:NoiseRemoval>
                <scan:ContentType>Document</scan:ContentType>
            </scan:ScanSettings>
        """.trimIndent()
    }

    private fun executeRequest(
        method: String,
        path: String,
        body: ByteArray?,
        contentType: String? = null,
        timeoutMs: Int = 5000,
        isCancelled: () -> Boolean = { false },
        onStreamProgress: ((Float, Long) -> Unit)? = null,
    ): HttpUsbResponse {
        val sb = StringBuilder()
        sb.append("$method $path HTTP/1.1\r\n")
        sb.append("Host: localhost\r\n")
        sb.append("User-Agent: DeskScanUSB/1.0\r\n")
        sb.append("Connection: keep-alive\r\n")
        if (body != null) {
            if (contentType != null) sb.append("Content-Type: $contentType\r\n")
            sb.append("Content-Length: ${body.size}\r\n")
        }
        sb.append("\r\n")

        val headerBytes = sb.toString().toByteArray(StandardCharsets.ISO_8859_1)
        val writtenHeader = transport.write(headerBytes, timeoutMs)
        if (writtenHeader < 0) {
            throw LedmException("USB bulk OUT write failed for $method $path (code $writtenHeader)")
        }
        if (body != null && body.isNotEmpty()) {
            val writtenBody = transport.write(body, timeoutMs)
            if (writtenBody < 0) {
                throw LedmException("USB bulk OUT body write failed for $method $path (code $writtenBody)")
            }
        }
        logger(LogLevel.TX, "$method $path (${headerBytes.size + (body?.size ?: 0)} B)")

        val rawStream = ByteArrayOutputStream()
        val readBuf = ByteArray(16 * 1024)
        var headerEndIndex = -1
        var statusLine = ""
        var headers = emptyMap<String, String>()
        var contentLength: Long? = null
        var isChunked = false
        var consecutiveTimeouts = 0

        while (consecutiveTimeouts < 6 && !isCancelled()) {
            val n = transport.read(readBuf, timeoutMs)
            if (n > 0) {
                consecutiveTimeouts = 0
                rawStream.write(readBuf, 0, n)
                val currentBytes = rawStream.toByteArray()

                if (headerEndIndex < 0) {
                    headerEndIndex = findHeaderEnd(currentBytes)
                    if (headerEndIndex >= 0) {
                        val headerText = String(currentBytes, 0, headerEndIndex, StandardCharsets.ISO_8859_1)
                        val lines = headerText.split("\r\n")
                        statusLine = lines.firstOrNull().orEmpty()
                        headers = lines.drop(1).mapNotNull { line ->
                            val colon = line.indexOf(':')
                            if (colon > 0) {
                                line.substring(0, colon).trim().lowercase() to line.substring(colon + 1).trim()
                            } else null
                        }.toMap()
                        contentLength = headers["content-length"]?.toLongOrNull()
                        isChunked = headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true
                    }
                }

                if (headerEndIndex >= 0) {
                    val bodyOffset = headerEndIndex + 4
                    val bodyReceived = (currentBytes.size - bodyOffset).coerceAtLeast(0).toLong()
                    onStreamProgress?.let { cb ->
                        val frac = if (contentLength != null && contentLength!! > 0L) {
                            (bodyReceived.toFloat() / contentLength!!.toFloat()).coerceIn(0.05f, 0.99f)
                        } else {
                            // Progressive estimate when scanner streams chunked data
                            (bodyReceived.toFloat() / (bodyReceived + 256_000f)).coerceIn(0.05f, 0.95f)
                        }
                        cb(frac, bodyReceived)
                    }

                    if (contentLength != null && bodyReceived >= contentLength!!) {
                        val finalBody = currentBytes.copyOfRange(bodyOffset, (bodyOffset + contentLength!!.toInt()).coerceAtMost(currentBytes.size))
                        return buildResponse(statusLine, headers, finalBody)
                    }
                    if (isChunked && containsChunkedTerminator(currentBytes, bodyOffset)) {
                        val decoded = decodeChunkedBody(currentBytes, bodyOffset)
                        return buildResponse(statusLine, headers, decoded)
                    }
                }
            } else {
                consecutiveTimeouts++
                if (headerEndIndex >= 0 && contentLength == null && !isChunked) {
                    val allBytes = rawStream.toByteArray()
                    val bodyOffset = headerEndIndex + 4
                    if (allBytes.size >= bodyOffset) {
                        return buildResponse(statusLine, headers, allBytes.copyOfRange(bodyOffset, allBytes.size))
                    }
                }
            }
        }

        if (isCancelled()) throw LedmException("Scan cancelled")
        if (headerEndIndex < 0) {
            throw LedmException("No HTTP/LEDM response from USB scanner for $method $path")
        }
        val fallbackBytes = rawStream.toByteArray()
        val bodyOffset = headerEndIndex + 4
        val bodySlice = if (fallbackBytes.size > bodyOffset) fallbackBytes.copyOfRange(bodyOffset, fallbackBytes.size) else ByteArray(0)
        return buildResponse(statusLine, headers, if (isChunked) decodeChunkedBody(fallbackBytes, bodyOffset) else bodySlice)
    }

    private fun buildResponse(statusLine: String, headers: Map<String, String>, body: ByteArray): HttpUsbResponse {
        val parts = statusLine.split(" ", limit = 3)
        val code = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val reason = parts.getOrNull(2).orEmpty()
        logger(LogLevel.RX, "HTTP $code $reason (${body.size} B)")
        return HttpUsbResponse(code, reason, headers, body)
    }

    private fun findHeaderEnd(bytes: ByteArray): Int {
        for (i in 0..bytes.size - 4) {
            if (bytes[i] == 13.toByte() && bytes[i + 1] == 10.toByte() &&
                bytes[i + 2] == 13.toByte() && bytes[i + 3] == 10.toByte()
            ) return i
        }
        return -1
    }

    private fun containsChunkedTerminator(bytes: ByteArray, start: Int): Boolean {
        val marker = "0\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1)
        for (i in start..bytes.size - marker.size) {
            var match = true
            for (j in marker.indices) {
                if (bytes[i + j] != marker[j]) {
                    match = false
                    break
                }
            }
            if (match) return true
        }
        return false
    }

    private fun decodeChunkedBody(bytes: ByteArray, start: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var cursor = start
        while (cursor < bytes.size) {
            var lineEnd = -1
            for (i in cursor until bytes.size - 1) {
                if (bytes[i] == 13.toByte() && bytes[i + 1] == 10.toByte()) {
                    lineEnd = i
                    break
                }
            }
            if (lineEnd < 0) break
            val sizeToken = String(bytes, cursor, lineEnd - cursor, StandardCharsets.ISO_8859_1)
                .substringBefore(';')
                .trim()
            val chunkSize = sizeToken.toIntOrNull(16) ?: break
            cursor = lineEnd + 2
            if (chunkSize == 0) break
            if (cursor + chunkSize > bytes.size) {
                out.write(bytes, cursor, bytes.size - cursor)
                break
            }
            out.write(bytes, cursor, chunkSize)
            cursor += chunkSize + 2 // skip trailing CRLF
        }
        return out.toByteArray()
    }

    private fun parseSimpleTag(xml: String, tagNames: List<String>): String? {
        return runCatching {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            parser.setInput(StringReader(xml))
            var activeTag: String? = null
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val name = parser.name
                        if (tagNames.any { it.equals(name, ignoreCase = true) }) {
                            activeTag = name
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (activeTag != null) {
                            val txt = parser.text?.trim()
                            if (!txt.isNullOrEmpty()) return txt
                        }
                    }
                    XmlPullParser.END_TAG -> activeTag = null
                }
                event = parser.next()
            }
            null
        }.getOrNull()
    }

    companion object {
        fun parseIeee1284DeviceId(raw: ByteArray, length: Int): String {
            if (length <= 2) return ""
            val declaredLen = ((raw[0].toInt() and 0xFF) shl 8) or (raw[1].toInt() and 0xFF)
            val end = minOf(length, declaredLen).coerceAtLeast(2)
            return String(raw, 2, end - 2, StandardCharsets.ISO_8859_1)
                .trim('\u0000', ' ', '\r', '\n')
        }

        fun parseIeee1284Field(deviceId: String, key: String): String? {
            return deviceId.split(';')
                .map { it.trim() }
                .firstOrNull { it.startsWith("$key:", ignoreCase = true) }
                ?.substringAfter(':')
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        }
    }
}

class LedmException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
