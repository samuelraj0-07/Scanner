package com.example.usb

import kotlin.math.roundToInt

object HpUsbConstants {
    const val VENDOR_ID_HP = 0x03F0 // 1008
    const val PID_DESKJET_1050 = 0x8911 // 35089 (J410 series)

    val KNOWN_HP_DESKJET_PIDS: Map<Int, String> = mapOf(
        0x8911 to "HP Deskjet 1050 (J410)",
        0x8A11 to "HP Deskjet 2050 (J510)",
        0x8C11 to "HP Deskjet 3050 (J610)",
        0xC111 to "HP Deskjet 1510",
        0xC211 to "HP Deskjet 2510",
        0xC311 to "HP Deskjet 2540",
        0x1217 to "HP Deskjet 1050A (J410g)",
    )

    // USB Interface classes
    const val USB_CLASS_PRINTER = 0x07
    const val USB_SUBCLASS_PRINTER = 0x01
    const val USB_PROTOCOL_BIDIR = 0x02
    const val USB_PROTOCOL_IPP_USB = 0x04
    const val USB_CLASS_VENDOR_SPEC = 0xFF
    const val USB_SUBCLASS_HP_LEDM = 0xCC

    // IEEE 1284 Printer Class GET_DEVICE_ID control transfer
    const val IEEE1284_REQUEST_TYPE_IN = 0xA1 // Dir: IN, Type: Class, Recipient: Interface
    const val IEEE1284_GET_DEVICE_ID = 0x00

    // HP Deskjet 1050 flatbed platen defaults (8.5" x 11.69" at 300 units/inch)
    const val DEFAULT_MAX_WIDTH_INCHES = 8.5f
    const val DEFAULT_MAX_HEIGHT_INCHES = 11.69f
    const val LEDM_COORD_UNITS_PER_INCH = 300f

    const val ACTION_USB_PERMISSION = "com.aistudio.deskscanusb.USB_PERMISSION"
}

enum class ColorMode(val label: String, val ledmColorSpace: String, val bitDepth: Int) {
    COLOR("Color", "Color", 8),
    GRAYSCALE("Grayscale", "Gray", 8),
    BLACK_AND_WHITE("B&W Text", "Gray", 8), // Post-processed crisp threshold on-device
}

enum class PagePreset(
    val label: String,
    val widthInches: Float,
    val heightInches: Float,
) {
    A4("A4", 8.27f, 11.69f),
    LETTER("Letter", 8.5f, 11.0f),
    PHOTO_4X6("4×6\"", 4.0f, 6.0f),
    ID_CARD("ID Card", 3.37f, 2.13f),
    CUSTOM("Custom", 8.5f, 11.69f),
}

enum class OutputFormat(val label: String, val extension: String, val mimeType: String) {
    PDF("PDF", "pdf", "application/pdf"),
    JPEG("JPEG", "jpg", "image/jpeg"),
    PNG("PNG", "png", "image/png"),
}

data class NormalizedCropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    val widthFraction: Float get() = (right - left).coerceIn(0.08f, 1f)
    val heightFraction: Float get() = (bottom - top).coerceIn(0.08f, 1f)

    fun toLedmCoords(maxWidthInches: Float, maxHeightInches: Float): LedmRect {
        val xOff = (left * maxWidthInches * HpUsbConstants.LEDM_COORD_UNITS_PER_INCH).roundToInt()
        val yOff = (top * maxHeightInches * HpUsbConstants.LEDM_COORD_UNITS_PER_INCH).roundToInt()
        val w = (widthFraction * maxWidthInches * HpUsbConstants.LEDM_COORD_UNITS_PER_INCH).roundToInt()
        val h = (heightFraction * maxHeightInches * HpUsbConstants.LEDM_COORD_UNITS_PER_INCH).roundToInt()
        return LedmRect(xOff, yOff, w.coerceAtLeast(32), h.coerceAtLeast(32))
    }

    companion object {
        fun forPreset(preset: PagePreset, maxW: Float, maxH: Float): NormalizedCropRect {
            val r = (preset.widthInches / maxW).coerceIn(0.15f, 1f)
            val b = (preset.heightInches / maxH).coerceIn(0.15f, 1f)
            return NormalizedCropRect(0f, 0f, r, b)
        }
    }
}

data class LedmRect(
    val xOffset: Int,
    val yOffset: Int,
    val width: Int,
    val height: Int,
)

data class ScanSettings(
    val colorMode: ColorMode = ColorMode.COLOR,
    val dpi: Int = 300,
    val preset: PagePreset = PagePreset.A4,
    val cropRect: NormalizedCropRect = NormalizedCropRect.forPreset(
        PagePreset.A4,
        HpUsbConstants.DEFAULT_MAX_WIDTH_INCHES,
        HpUsbConstants.DEFAULT_MAX_HEIGHT_INCHES,
    ),
    val outputFormat: OutputFormat = OutputFormat.PDF,
    val jpegQuality: Int = 88,
)

data class ScannerCapabilities(
    val modelName: String = "HP Deskjet 1050 (J410)",
    val protocolLabel: String = "HP-LEDM-SCAN (USB)",
    val maxWidthInches: Float = HpUsbConstants.DEFAULT_MAX_WIDTH_INCHES,
    val maxHeightInches: Float = HpUsbConstants.DEFAULT_MAX_HEIGHT_INCHES,
    val supportedDpis: List<Int> = listOf(75, 150, 200, 300, 600, 1200),
    val supportsColor: Boolean = true,
    val supportsGrayscale: Boolean = true,
    val rawStatus: String = "Unknown",
    val firmwareVersion: String = "Unknown",
    val ieee1284Id: String = "",
)

data class UsbEndpointInfo(
    val address: Int,
    val directionLabel: String,
    val typeLabel: String,
    val maxPacketSize: Int,
) {
    val addressHex: String get() = "0x%02X".format(address)
}

data class UsbInterfaceInfo(
    val id: Int,
    val interfaceClass: Int,
    val interfaceSubclass: Int,
    val interfaceProtocol: Int,
    val roleLabel: String,
    val isScanChannel: Boolean,
    val endpoints: List<UsbEndpointInfo>,
) {
    val classTriple: String
        get() = "%02X/%02X/%02X".format(interfaceClass, interfaceSubclass, interfaceProtocol)
}

data class UsbDeviceDescriptorInfo(
    val deviceName: String,
    val vendorId: Int,
    val productId: Int,
    val manufacturerName: String?,
    val productName: String?,
    val serialNumber: String?,
    val deviceClass: Int,
    val hasPermission: Boolean,
    val isHpVendor: Boolean,
    val isDeskjet1050: Boolean,
    val interfaces: List<UsbInterfaceInfo>,
) {
    val vidPidHex: String get() = "%04X:%04X".format(vendorId, productId)
    val displayTitle: String
        get() = HpUsbConstants.KNOWN_HP_DESKJET_PIDS[productId]?.takeIf { isHpVendor }
            ?: productName?.takeIf { it.isNotBlank() }
            ?: if (isHpVendor) "HP USB Device ($vidPidHex)" else "USB Device ($vidPidHex)"
    val scanInterface: UsbInterfaceInfo?
        get() = interfaces.firstOrNull { it.isScanChannel }
}

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data class PermissionRequired(val device: UsbDeviceDescriptorInfo) : ConnectionState
    data class Connecting(val device: UsbDeviceDescriptorInfo, val stage: String) : ConnectionState
    data class Ready(
        val device: UsbDeviceDescriptorInfo,
        val capabilities: ScannerCapabilities,
        val scannerStatus: String,
    ) : ConnectionState
    data class Scanning(
        val device: UsbDeviceDescriptorInfo,
        val progressFraction: Float,
        val statusMessage: String,
        val bytesReceived: Long,
    ) : ConnectionState
    data class Error(
        val message: String,
        val details: String,
        val device: UsbDeviceDescriptorInfo? = null,
    ) : ConnectionState
}

enum class LogLevel { INFO, TX, RX, WARN, ERROR }

data class ProtocolLogEntry(
    val timestampMs: Long,
    val level: LogLevel,
    val message: String,
)
