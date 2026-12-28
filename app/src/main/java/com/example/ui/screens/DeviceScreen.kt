package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.components.formatLogTime
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.StatusReadyGreen
import com.example.ui.theme.StatusWarningAmber
import com.example.usb.ConnectionState
import com.example.usb.LogLevel
import com.example.usb.ProtocolLogEntry
import com.example.usb.UsbDeviceDescriptorInfo

@Composable
fun DeviceScreen(
    isUsbHostSupported: Boolean,
    connectionState: ConnectionState,
    attachedDevices: List<UsbDeviceDescriptorInfo>,
    protocolLogs: List<ProtocolLogEntry>,
    onRefreshUsb: () -> Unit,
    onRequestPermission: (String) -> Unit,
    onTestStatus: () -> Unit,
    onResetUsb: () -> Unit,
    onClearLogs: () -> Unit,
    onCopiedNotice: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val clipboard = LocalClipboardManager.current
    var showGuide by remember { mutableStateOf(attachedDevices.isEmpty()) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "USB Device & Logs",
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Text(
                        text = "Target profile: HP Deskjet 1050 (03F0:8911)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onRefreshUsb, modifier = Modifier.testTag("device_refresh_button")) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Rescan USB bus", tint = MaterialTheme.colorScheme.primary)
                }
            }

            // Hardware Quick Status Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MetricTile(
                    label = "USB OTG Host",
                    value = if (isUsbHostSupported) "Supported" else "Unavailable",
                    highlight = isUsbHostSupported,
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = "Attached Devices",
                    value = attachedDevices.size.toString(),
                    highlight = attachedDevices.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                )
            }

            // Connected Capabilities & Actions
            if (connectionState is ConnectionState.Ready) {
                val caps = connectionState.capabilities
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = StatusReadyGreen, modifier = Modifier.size(20.dp))
                            Text(caps.modelName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        }
                        SpecRow("Protocol", caps.protocolLabel)
                        SpecRow("Platen Size", "${caps.maxWidthInches}\" × ${caps.maxHeightInches}\"")
                        SpecRow("Resolutions", caps.supportedDpis.joinToString(", ") + " DPI")
                        SpecRow("Scanner State", connectionState.scannerStatus)
                        if (caps.ieee1284Id.isNotBlank()) {
                            SpecRow("IEEE 1284 ID", caps.ieee1284Id)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = onTestStatus,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("test_status_button"),
                            ) {
                                Text("Ping /Scan/Status")
                            }
                            OutlinedButton(
                                onClick = onResetUsb,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("reset_usb_button"),
                            ) {
                                Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Reset USB")
                            }
                        }
                    }
                }
            }

            // Attached USB Bus Enumeration
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.Usb, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            Text("USB Bus Enumeration", style = MaterialTheme.typography.titleMedium)
                        }
                        if (attachedDevices.isEmpty()) {
                            Text(
                                text = "0 devices",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    if (attachedDevices.isEmpty()) {
                        Text(
                            text = "No USB peripherals detected. Plug your HP Deskjet 1050 into this phone using a USB-A to USB-B printer cable + USB-OTG adapter, and ensure the printer power button is ON.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        attachedDevices.forEachIndexed { idx, dev ->
                            if (idx > 0) HorizontalDivider()
                            UsbDeviceBlock(
                                device = dev,
                                onRequestPermission = { onRequestPermission(dev.deviceName) },
                            )
                        }
                    }
                }
            }

            // Expandable HP Deskjet 1050 USB-OTG Setup Guide
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showGuide = !showGuide }
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.Cable, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            Text("HP Deskjet 1050 Setup Guide", style = MaterialTheme.typography.titleMedium)
                        }
                        Icon(
                            imageVector = if (showGuide) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = "Toggle guide",
                        )
                    }
                    AnimatedVisibility(visible = showGuide) {
                        Column(
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            GuideStep("1", "Connect the printer's square USB-B port to a USB-A cable, then plug into a USB-OTG adapter on your phone.")
                            GuideStep("2", "Power on the HP Deskjet 1050 (green power LED solid) and place your document face-down at the top-right glass arrow.")
                            GuideStep("3", "Accept Android's USB access prompt when DeskScan USB detects VID:PID 03F0:8911 (HP Deskjet 1050 J410).")
                            GuideStep("4", "If the printer does not appear, confirm USB-OTG is enabled in phone settings and test with a data-capable OTG adapter.")
                        }
                    }
                }
            }

            // Live USB Protocol Log Terminal
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            Text("Protocol Log", style = MaterialTheme.typography.titleMedium)
                        }
                        Row {
                            IconButton(
                                onClick = {
                                    val text = protocolLogs.joinToString("\n") {
                                        "${formatLogTime(it.timestampMs)} [${it.level}] ${it.message}"
                                    }
                                    clipboard.setText(AnnotatedString(text))
                                    onCopiedNotice("Protocol log copied")
                                },
                                modifier = Modifier.testTag("copy_log_button"),
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy log", modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = onClearLogs,
                                modifier = Modifier.testTag("clear_log_button"),
                            ) {
                                Icon(Icons.Filled.DeleteSweep, contentDescription = "Clear log", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    if (protocolLogs.isEmpty()) {
                        Text(
                            text = "No USB events recorded yet.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    MaterialTheme.colorScheme.surfaceContainer,
                                    RoundedCornerShape(10.dp),
                                )
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            protocolLogs.takeLast(30).reversed().forEach { entry ->
                                val tagColor = when (entry.level) {
                                    LogLevel.TX -> MaterialTheme.colorScheme.primary
                                    LogLevel.RX -> StatusReadyGreen
                                    LogLevel.WARN -> StatusWarningAmber
                                    LogLevel.ERROR -> MaterialTheme.colorScheme.error
                                    LogLevel.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                Text(
                                    text = "${formatLogTime(entry.timestampMs)} [${entry.level}] ${entry.message}",
                                    fontFamily = JetBrainsMono,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tagColor,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    highlight: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun UsbDeviceBlock(
    device: UsbDeviceDescriptorInfo,
    onRequestPermission: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = device.displayTitle,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "VID:PID ${device.vidPidHex} • ${device.deviceName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!device.hasPermission) {
                Button(onClick = onRequestPermission) {
                    Text("Allow")
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = StatusReadyGreen.copy(alpha = 0.14f),
                ) {
                    Text(
                        text = "GRANTED",
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusReadyGreen,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
        device.interfaces.forEach { iface ->
            val epsSummary = iface.endpoints.joinToString("  ") {
                "${it.directionLabel}:${it.addressHex}(${it.typeLabel}/${it.maxPacketSize})"
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (iface.isScanChannel) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                else MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(8.dp)) {
                    Text(
                        text = "IF #${iface.id}  ${iface.classTriple}  •  ${iface.roleLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (epsSummary.isNotBlank()) {
                        Text(
                            text = epsSummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SpecRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.36f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(0.64f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun GuideStep(number: String, text: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(22.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = number,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}
