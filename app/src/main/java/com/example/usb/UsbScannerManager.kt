package com.example.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

class UsbScannerManager(private val context: Context) {
    private val usbManager: UsbManager? =
        context.getSystemService(Context.USB_SERVICE) as? UsbManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _isUsbHostSupported = MutableStateFlow(
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)
    )
    val isUsbHostSupported: StateFlow<Boolean> = _isUsbHostSupported.asStateFlow()

    private val _attachedDevices = MutableStateFlow<List<UsbDeviceDescriptorInfo>>(emptyList())
    val attachedDevices: StateFlow<List<UsbDeviceDescriptorInfo>> = _attachedDevices.asStateFlow()

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _protocolLogs = MutableStateFlow<List<ProtocolLogEntry>>(emptyList())
    val protocolLogs: StateFlow<List<ProtocolLogEntry>> = _protocolLogs.asStateFlow()

    private var activeDevice: UsbDevice? = null
    private var activeConnection: UsbDeviceConnection? = null
    private var claimedInterface: UsbInterface? = null
    private var bulkInEndpoint: UsbEndpoint? = null
    private var bulkOutEndpoint: UsbEndpoint? = null
    private var activeProtocol: HpLedmProtocol? = null
    private var activeJobPath: String? = null
    private var activeCapabilities: ScannerCapabilities = ScannerCapabilities()
    private val cancelRequested = AtomicBoolean(false)
    private var isReceiverRegistered = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val device: UsbDevice? = extractUsbDevice(intent)
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    log(LogLevel.INFO, "USB attached: ${device?.deviceName ?: "unknown"}")
                    refreshDevices(autoConnect = true)
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    log(LogLevel.WARN, "USB detached: ${device?.deviceName ?: "unknown"}")
                    if (device != null && activeDevice?.deviceName == device.deviceName) {
                        closeActiveSession()
                    }
                    refreshDevices(autoConnect = false)
                }
                HpUsbConstants.ACTION_USB_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (granted && device != null) {
                        log(LogLevel.INFO, "USB permission granted for ${device.deviceName}")
                        connectToDevice(device)
                    } else {
                        log(LogLevel.WARN, "USB permission denied by user")
                        refreshDevices(autoConnect = false)
                    }
                }
            }
        }
    }

    fun startMonitoring() {
        if (!isReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
                addAction(HpUsbConstants.ACTION_USB_PERMISSION)
            }
            ContextCompat.registerReceiver(
                context,
                usbReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            isReceiverRegistered = true
            log(LogLevel.INFO, "USB host monitor active (hostSupported=${_isUsbHostSupported.value})")
        }
        refreshDevices(autoConnect = true)
    }

    fun stopMonitoring() {
        if (isReceiverRegistered) {
            runCatching { context.unregisterReceiver(usbReceiver) }
            isReceiverRegistered = false
        }
        closeActiveSession()
    }

    fun handleUsbIntent(intent: Intent?) {
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            val device = extractUsbDevice(intent)
            log(LogLevel.INFO, "Launched via USB_DEVICE_ATTACHED: ${device?.deviceName ?: "checking list"}")
            refreshDevices(autoConnect = true)
        }
    }

    fun refreshDevices(autoConnect: Boolean = false) {
        val manager = usbManager
        if (manager == null) {
            _connectionState.value = ConnectionState.Error(
                message = "USB service unavailable",
                details = "This Android device did not provide android.hardware.usb.UsbManager.",
            )
            return
        }

        val devices = manager.deviceList.values.toList()
        val descriptors = devices.map { describeDevice(it, manager.hasPermission(it)) }
            .sortedByDescending { scoreDevicePriority(it) }
        _attachedDevices.value = descriptors

        if (devices.isEmpty()) {
            log(LogLevel.INFO, "USB scan: 0 devices attached")
            if (activeConnection != null) closeActiveSession()
            _connectionState.value = ConnectionState.Disconnected
            return
        }

        val preferred = devices.maxByOrNull { scoreDevicePriority(describeDevice(it, manager.hasPermission(it))) }
            ?: return
        val preferredDesc = describeDevice(preferred, manager.hasPermission(preferred))
        log(LogLevel.INFO, "Found ${devices.size} USB device(s). Primary: ${preferredDesc.displayTitle} [${preferredDesc.vidPidHex}]")

        if (activeDevice?.deviceName == preferred.deviceName &&
            activeConnection != null &&
            _connectionState.value is ConnectionState.Ready
        ) {
            return
        }

        if (!preferredDesc.hasPermission) {
            _connectionState.value = ConnectionState.PermissionRequired(preferredDesc)
            if (autoConnect && preferredDesc.isHpVendor) {
                requestPermission(preferredDesc.deviceName)
            }
        } else if (autoConnect) {
            connectToDevice(preferred)
        } else {
            _connectionState.value = ConnectionState.PermissionRequired(preferredDesc)
        }
    }

    fun requestPermission(deviceName: String? = null) {
        val manager = usbManager ?: return
        val target = if (deviceName != null) {
            manager.deviceList.values.firstOrNull { it.deviceName == deviceName }
        } else {
            manager.deviceList.values.maxByOrNull { scoreDevicePriority(describeDevice(it, manager.hasPermission(it))) }
        }

        if (target == null) {
            log(LogLevel.WARN, "No USB device found to request permission for")
            refreshDevices(autoConnect = false)
            return
        }

        if (manager.hasPermission(target)) {
            connectToDevice(target)
            return
        }

        val intent = Intent(HpUsbConstants.ACTION_USB_PERMISSION).setPackage(context.packageName)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getBroadcast(context, 0, intent, flags)
        log(LogLevel.INFO, "Requesting Android USB permission for ${target.deviceName}...")
        manager.requestPermission(target, pi)
    }

    fun connectToDevice(device: UsbDevice) {
        val manager = usbManager ?: return
        val desc = describeDevice(device, manager.hasPermission(device))
        if (!desc.hasPermission) {
            _connectionState.value = ConnectionState.PermissionRequired(desc)
            return
        }

        scope.launch {
            closeActiveSession()
            _connectionState.value = ConnectionState.Connecting(desc, "Opening USB device handle…")

            val conn = manager.openDevice(device)
            if (conn == null) {
                log(LogLevel.ERROR, "UsbManager.openDevice() returned null for ${desc.vidPidHex}")
                _connectionState.value = ConnectionState.Error(
                    message = "Unable to open USB device",
                    details = "Check OTG cable power and ensure no other print app is holding ${desc.displayTitle}.",
                    device = desc,
                )
                return@launch
            }

            activeDevice = device
            activeConnection = conn

            // Attempt IEEE 1284 Device ID via printer class interface (if present)
            var ieee1284Id = ""
            val printerIf = findInterface(device) {
                it.interfaceClass == HpUsbConstants.USB_CLASS_PRINTER
            }
            if (printerIf != null) {
                _connectionState.value = ConnectionState.Connecting(desc, "Reading IEEE 1284 Device ID…")
                val idBuf = ByteArray(1024)
                val len = conn.controlTransfer(
                    HpUsbConstants.IEEE1284_REQUEST_TYPE_IN,
                    HpUsbConstants.IEEE1284_GET_DEVICE_ID,
                    0,
                    printerIf.id,
                    idBuf,
                    idBuf.size,
                    2500,
                )
                if (len > 2) {
                    ieee1284Id = HpLedmProtocol.parseIeee1284DeviceId(idBuf, len)
                    log(LogLevel.RX, "IEEE 1284 ID: $ieee1284Id")
                }
            }

            // Pick best bidirectional bulk scan interface (prefer FF/CC/00 HP-LEDM, then 07/01/04 IPP-USB)
            val scanIf = findBestScanInterface(device)
            if (scanIf == null) {
                val msg = "No LEDM or bulk scan interface found on ${desc.displayTitle} (${desc.vidPidHex})."
                log(LogLevel.ERROR, msg)
                _connectionState.value = ConnectionState.Error(
                    message = "Incompatible USB interface",
                    details = "Expected HP-LEDM (FF/CC/00) or IPP-USB (07/01/04) bulk endpoints. Open the Device tab to inspect all interfaces.",
                    device = desc,
                )
                closeActiveSession()
                return@launch
            }

            val epIn = findBulkEndpoint(scanIf, UsbConstants.USB_DIR_IN)
            val epOut = findBulkEndpoint(scanIf, UsbConstants.USB_DIR_OUT)
            if (epIn == null || epOut == null) {
                log(LogLevel.ERROR, "Interface #${scanIf.id} missing bulk IN/OUT endpoints")
                _connectionState.value = ConnectionState.Error(
                    message = "Missing USB bulk endpoints",
                    details = "Interface #${scanIf.id} (${scanIf.interfaceClass}/${scanIf.interfaceSubclass}) does not expose both IN and OUT bulk endpoints.",
                    device = desc,
                )
                closeActiveSession()
                return@launch
            }

            if (!conn.claimInterface(scanIf, true)) {
                log(LogLevel.ERROR, "claimInterface(${scanIf.id}) failed")
                _connectionState.value = ConnectionState.Error(
                    message = "USB interface busy",
                    details = "Android denied exclusive access to interface #${scanIf.id}. Unplug and reconnect the OTG cable.",
                    device = desc,
                )
                closeActiveSession()
                return@launch
            }

            claimedInterface = scanIf
            bulkInEndpoint = epIn
            bulkOutEndpoint = epOut
            log(LogLevel.INFO, "Claimed IF #${scanIf.id} (${interfaceRole(scanIf)}) IN=${"0x%02X".format(epIn.address)} OUT=${"0x%02X".format(epOut.address)}")

            val transport = AndroidUsbBulkTransport(conn, epIn, epOut)
            val protocol = HpLedmProtocol(transport, ::log)
            activeProtocol = protocol

            _connectionState.value = ConnectionState.Connecting(desc, "Querying HP-LEDM capabilities…")
            val caps = protocol.fetchCapabilities(ieee1284Id, desc.displayTitle)
            activeCapabilities = caps
            log(LogLevel.INFO, "Scanner ready: ${caps.modelName} | ${caps.maxWidthInches}\"×${caps.maxHeightInches}\" | Status=${caps.rawStatus}")
            _connectionState.value = ConnectionState.Ready(
                device = desc,
                capabilities = caps,
                scannerStatus = caps.rawStatus,
            )
        }
    }

    suspend fun queryStatusNow(): Result<String> = withContext(Dispatchers.IO) {
        val protocol = activeProtocol ?: return@withContext Result.failure(IllegalStateException("Scanner not connected"))
        runCatching {
            val status = protocol.checkStatus()
            val cur = _connectionState.value
            if (cur is ConnectionState.Ready) {
                _connectionState.value = cur.copy(
                    scannerStatus = status,
                    capabilities = cur.capabilities.copy(rawStatus = status),
                )
            }
            status
        }
    }

    suspend fun performScan(settings: ScanSettings): Result<ByteArray> = withContext(Dispatchers.IO) {
        val protocol = activeProtocol
            ?: return@withContext Result.failure(IllegalStateException("No USB scanner connected"))
        val deviceDesc = (_connectionState.value as? ConnectionState.Ready)?.device
            ?: (_connectionState.value as? ConnectionState.Error)?.device
            ?: return@withContext Result.failure(IllegalStateException("Scanner is not in Ready state"))

        cancelRequested.set(false)
        var jobPath: String? = null
        try {
            _connectionState.value = ConnectionState.Scanning(
                device = deviceDesc,
                progressFraction = 0.04f,
                statusMessage = "Sending scan settings to flatbed…",
                bytesReceived = 0L,
            )
            jobPath = protocol.startScanJob(settings, activeCapabilities)
            activeJobPath = jobPath

            _connectionState.value = ConnectionState.Scanning(
                device = deviceDesc,
                progressFraction = 0.12f,
                statusMessage = "Warming optical lamp…",
                bytesReceived = 0L,
            )
            val binaryPath = protocol.pollForBinaryUrl(jobPath) { cancelRequested.get() }

            val imageBytes = protocol.downloadBinaryImage(
                binaryPath = binaryPath,
                isCancelled = { cancelRequested.get() },
                onProgress = { frac, bytes ->
                    val mapped = 0.15f + (frac * 0.85f)
                    _connectionState.value = ConnectionState.Scanning(
                        device = deviceDesc,
                        progressFraction = mapped.coerceIn(0.15f, 0.99f),
                        statusMessage = "Reading image stream…",
                        bytesReceived = bytes,
                    )
                },
            )

            activeJobPath = null
            _connectionState.value = ConnectionState.Ready(
                device = deviceDesc,
                capabilities = activeCapabilities,
                scannerStatus = "Idle",
            )
            Result.success(imageBytes)
        } catch (t: Throwable) {
            if (cancelRequested.get() && jobPath != null) {
                protocol.cancelJob(jobPath)
            }
            activeJobPath = null
            log(LogLevel.ERROR, "Scan failed: ${t.message}")
            _connectionState.value = ConnectionState.Error(
                message = if (cancelRequested.get()) "Scan cancelled" else "USB scan failed",
                details = t.message ?: "Unknown USB transfer error",
                device = deviceDesc,
            )
            Result.failure(t)
        }
    }

    fun cancelActiveScan() {
        cancelRequested.set(true)
        val path = activeJobPath
        val protocol = activeProtocol
        if (path != null && protocol != null) {
            scope.launch { protocol.cancelJob(path) }
        }
    }

    fun disconnectAndReset() {
        cancelRequested.set(true)
        closeActiveSession()
        log(LogLevel.INFO, "USB session reset by user")
        refreshDevices(autoConnect = false)
    }

    fun clearLogs() {
        _protocolLogs.value = emptyList()
    }

    private fun closeActiveSession() {
        val conn = activeConnection
        val iface = claimedInterface
        if (conn != null) {
            if (iface != null) {
                runCatching { conn.releaseInterface(iface) }
            }
            runCatching { conn.close() }
        }
        activeConnection = null
        claimedInterface = null
        bulkInEndpoint = null
        bulkOutEndpoint = null
        activeProtocol = null
        activeDevice = null
        activeJobPath = null
    }

    private fun findBestScanInterface(device: UsbDevice): UsbInterface? {
        val all = (0 until device.interfaceCount).map { device.getInterface(it) }
        return all.firstOrNull {
            it.interfaceClass == HpUsbConstants.USB_CLASS_VENDOR_SPEC &&
                it.interfaceSubclass == HpUsbConstants.USB_SUBCLASS_HP_LEDM &&
                hasBulkPair(it)
        } ?: all.firstOrNull {
            it.interfaceClass == HpUsbConstants.USB_CLASS_PRINTER &&
                it.interfaceProtocol == HpUsbConstants.USB_PROTOCOL_IPP_USB &&
                hasBulkPair(it)
        } ?: all.firstOrNull {
            it.interfaceClass == HpUsbConstants.USB_CLASS_VENDOR_SPEC && hasBulkPair(it)
        } ?: all.firstOrNull {
            it.interfaceClass == HpUsbConstants.USB_CLASS_PRINTER && hasBulkPair(it)
        }
    }

    private fun findInterface(device: UsbDevice, predicate: (UsbInterface) -> Boolean): UsbInterface? {
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            if (predicate(iface)) return iface
        }
        return null
    }

    private fun hasBulkPair(iface: UsbInterface): Boolean {
        return findBulkEndpoint(iface, UsbConstants.USB_DIR_IN) != null &&
            findBulkEndpoint(iface, UsbConstants.USB_DIR_OUT) != null
    }

    private fun findBulkEndpoint(iface: UsbInterface, direction: Int): UsbEndpoint? {
        for (i in 0 until iface.endpointCount) {
            val ep = iface.getEndpoint(i)
            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK && ep.direction == direction) {
                return ep
            }
        }
        return null
    }

    private fun describeDevice(device: UsbDevice, hasPermission: Boolean): UsbDeviceDescriptorInfo {
        val interfaces = (0 until device.interfaceCount).map { idx ->
            val iface = device.getInterface(idx)
            val role = interfaceRole(iface)
            val isScan = (iface.interfaceClass == HpUsbConstants.USB_CLASS_VENDOR_SPEC &&
                iface.interfaceSubclass == HpUsbConstants.USB_SUBCLASS_HP_LEDM) ||
                (iface.interfaceClass == HpUsbConstants.USB_CLASS_PRINTER &&
                    iface.interfaceProtocol == HpUsbConstants.USB_PROTOCOL_IPP_USB)
            val eps = (0 until iface.endpointCount).map { eIdx ->
                val ep = iface.getEndpoint(eIdx)
                UsbEndpointInfo(
                    address = ep.address,
                    directionLabel = if (ep.direction == UsbConstants.USB_DIR_IN) "IN" else "OUT",
                    typeLabel = when (ep.type) {
                        UsbConstants.USB_ENDPOINT_XFER_BULK -> "BULK"
                        UsbConstants.USB_ENDPOINT_XFER_INT -> "INT"
                        UsbConstants.USB_ENDPOINT_XFER_ISOC -> "ISOC"
                        else -> "CTRL"
                    },
                    maxPacketSize = ep.maxPacketSize,
                )
            }
            UsbInterfaceInfo(
                id = iface.id,
                interfaceClass = iface.interfaceClass,
                interfaceSubclass = iface.interfaceSubclass,
                interfaceProtocol = iface.interfaceProtocol,
                roleLabel = role,
                isScanChannel = isScan && hasBulkPair(iface),
                endpoints = eps,
            )
        }
        return UsbDeviceDescriptorInfo(
            deviceName = device.deviceName,
            vendorId = device.vendorId,
            productId = device.productId,
            manufacturerName = runCatching { device.manufacturerName }.getOrNull(),
            productName = runCatching { device.productName }.getOrNull(),
            serialNumber = if (hasPermission) runCatching { device.serialNumber }.getOrNull() else null,
            deviceClass = device.deviceClass,
            hasPermission = hasPermission,
            isHpVendor = device.vendorId == HpUsbConstants.VENDOR_ID_HP,
            isDeskjet1050 = device.vendorId == HpUsbConstants.VENDOR_ID_HP &&
                device.productId == HpUsbConstants.PID_DESKJET_1050,
            interfaces = interfaces,
        )
    }

    private fun interfaceRole(iface: UsbInterface): String = when {
        iface.interfaceClass == HpUsbConstants.USB_CLASS_VENDOR_SPEC &&
            iface.interfaceSubclass == HpUsbConstants.USB_SUBCLASS_HP_LEDM -> "HP-LEDM Scan"
        iface.interfaceClass == HpUsbConstants.USB_CLASS_PRINTER &&
            iface.interfaceProtocol == HpUsbConstants.USB_PROTOCOL_IPP_USB -> "IPP-over-USB"
        iface.interfaceClass == HpUsbConstants.USB_CLASS_PRINTER &&
            iface.interfaceProtocol == HpUsbConstants.USB_PROTOCOL_BIDIR -> "USB Printer (Bi-Dir)"
        iface.interfaceClass == HpUsbConstants.USB_CLASS_PRINTER -> "USB Printer"
        iface.interfaceClass == HpUsbConstants.USB_CLASS_VENDOR_SPEC -> "Vendor Specific"
        else -> "Class 0x%02X".format(iface.interfaceClass)
    }

    private fun scoreDevicePriority(info: UsbDeviceDescriptorInfo): Int {
        var score = 0
        if (info.isDeskjet1050) score += 100
        if (info.isHpVendor) score += 50
        if (info.interfaces.any { it.isScanChannel }) score += 25
        if (info.interfaces.any { it.interfaceClass == HpUsbConstants.USB_CLASS_PRINTER }) score += 10
        return score
    }

    private fun extractUsbDevice(intent: Intent): UsbDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
    }

    private fun log(level: LogLevel, message: String) {
        val entry = ProtocolLogEntry(System.currentTimeMillis(), level, message)
        _protocolLogs.update { list ->
            (list + entry).takeLast(120)
        }
    }
}

private class AndroidUsbBulkTransport(
    private val connection: UsbDeviceConnection,
    private val endpointIn: UsbEndpoint,
    private val endpointOut: UsbEndpoint,
) : UsbBulkTransport {
    override fun write(data: ByteArray, timeoutMs: Int): Int {
        var total = 0
        val chunkLimit = 16 * 1024
        while (total < data.size) {
            val len = minOf(chunkLimit, data.size - total)
            val slice = if (total == 0 && len == data.size) data else data.copyOfRange(total, total + len)
            val n = connection.bulkTransfer(endpointOut, slice, len, timeoutMs)
            if (n < 0) return n
            total += n
        }
        return total
    }

    override fun read(buffer: ByteArray, timeoutMs: Int): Int {
        return connection.bulkTransfer(endpointIn, buffer, buffer.size, timeoutMs)
    }
}
