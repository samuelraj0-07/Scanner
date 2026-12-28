package com.example

import com.example.usb.ColorMode
import com.example.usb.HpLedmProtocol
import com.example.usb.HpUsbConstants
import com.example.usb.LogLevel
import com.example.usb.NormalizedCropRect
import com.example.usb.PagePreset
import com.example.usb.ScanSettings
import com.example.usb.UsbBulkTransport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HpLedmProtocolTest {

    private class FakeTransport(private val responses: List<ByteArray>) : UsbBulkTransport {
        val written = mutableListOf<String>()
        private var respIdx = 0
        private var offset = 0

        override fun write(data: ByteArray, timeoutMs: Int): Int {
            written.add(String(data, StandardCharsets.ISO_8859_1))
            return data.size
        }

        override fun read(buffer: ByteArray, timeoutMs: Int): Int {
            if (respIdx >= responses.size) return 0
            val cur = responses[respIdx]
            if (offset >= cur.size) {
                respIdx++
                offset = 0
                return 0
            }
            val n = minOf(buffer.size, cur.size - offset)
            System.arraycopy(cur, offset, buffer, 0, n)
            offset += n
            return n
        }
    }

    @Test
    fun `parse IEEE 1284 device id extracts HP Deskjet 1050 model`() {
        val idString = "MFG:HP;MDL:Deskjet 1050 J410 series;CMD:PCL3GUI,PJL,AUTOMATIC,DW-PCL;DES:HP Deskjet 1050 J410;"
        val payload = idString.toByteArray(StandardCharsets.ISO_8859_1)
        val totalLen = payload.size + 2
        val raw = ByteArray(totalLen)
        raw[0] = ((totalLen shr 8) and 0xFF).toByte()
        raw[1] = (totalLen and 0xFF).toByte()
        System.arraycopy(payload, 0, raw, 2, payload.size)

        val decoded = HpLedmProtocol.parseIeee1284DeviceId(raw, raw.size)
        assertEquals("Deskjet 1050 J410 series", HpLedmProtocol.parseIeee1284Field(decoded, "MDL"))
        assertEquals("HP", HpLedmProtocol.parseIeee1284Field(decoded, "MFG"))
    }

    @Test
    fun `startScanJob posts ScanSettings XML and reads Location header`() {
        val response = (
            "HTTP/1.1 201 Created\r\n" +
                "Location: http://localhost/Scan/Jobs/42\r\n" +
                "Content-Length: 0\r\n\r\n"
            ).toByteArray(StandardCharsets.ISO_8859_1)
        val transport = FakeTransport(listOf(response))
        val logs = mutableListOf<Pair<LogLevel, String>>()
        val protocol = HpLedmProtocol(transport) { lvl, msg -> logs.add(lvl to msg) }

        val settings = ScanSettings(
            colorMode = ColorMode.COLOR,
            dpi = 300,
            preset = PagePreset.A4,
            cropRect = NormalizedCropRect(0f, 0f, 0.97f, 1f),
        )
        val caps = com.example.usb.ScannerCapabilities()
        val jobPath = protocol.startScanJob(settings, caps)

        assertEquals("/Scan/Jobs/42", jobPath)
        val sentXml = transport.written.joinToString("")
        assertTrue(sentXml.contains("POST /Scan/Jobs HTTP/1.1"))
        assertTrue(sentXml.contains("<scan:XResolution>300</scan:XResolution>"))
        assertTrue(sentXml.contains("<scan:ColorSpace>Color</scan:ColorSpace>"))
        assertTrue(sentXml.contains("<scan:InputSource>Platen</scan:InputSource>"))
    }

    @Test
    fun `downloadBinaryImage decodes HTTP chunked transfer cleanly`() {
        val jpegChunk1 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val jpegChunk2 = byteArrayOf(0x00, 0x10, 0xFF.toByte(), 0xD9.toByte())
        val header = "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nContent-Type: image/jpeg\r\n\r\n"
            .toByteArray(StandardCharsets.ISO_8859_1)
        val chunkedPayload = header +
            "4\r\n".toByteArray(StandardCharsets.ISO_8859_1) + jpegChunk1 + "\r\n".toByteArray(StandardCharsets.ISO_8859_1) +
            "4\r\n".toByteArray(StandardCharsets.ISO_8859_1) + jpegChunk2 + "\r\n".toByteArray(StandardCharsets.ISO_8859_1) +
            "0\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1)

        val transport = FakeTransport(listOf(chunkedPayload))
        val protocol = HpLedmProtocol(transport) { _, _ -> }

        val result = protocol.downloadBinaryImage("/Scan/Jobs/42/Pages/1", { false }) { _, _ -> }
        assertArrayEquals(jpegChunk1 + jpegChunk2, result)
    }

    @Test
    fun `crop rect maps accurately to HP LEDM 300-unit flatbed coordinates`() {
        val rect = NormalizedCropRect.forPreset(
            PagePreset.PHOTO_4X6,
            HpUsbConstants.DEFAULT_MAX_WIDTH_INCHES,
            HpUsbConstants.DEFAULT_MAX_HEIGHT_INCHES,
        ).toLedmCoords(HpUsbConstants.DEFAULT_MAX_WIDTH_INCHES, HpUsbConstants.DEFAULT_MAX_HEIGHT_INCHES)

        assertEquals(0, rect.xOffset)
        assertEquals(0, rect.yOffset)
        assertEquals(1200, rect.width)
        assertEquals(1800, rect.height)
    }
}
