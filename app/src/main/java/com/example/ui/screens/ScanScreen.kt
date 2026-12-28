package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Scanner
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.UsbOff
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.ui.components.FlatbedPreviewCanvas
import com.example.ui.components.formatBytes
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.StatusReadyGreen
import com.example.ui.theme.StatusReadyGreenDark
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.StatusWarningAmberDark
import com.example.usb.ColorMode
import com.example.usb.ConnectionState
import com.example.usb.HpUsbConstants
import com.example.usb.NormalizedCropRect
import com.example.usb.OutputFormat
import com.example.usb.PagePreset
import com.example.usb.ScanSettings
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun ScanScreen(
    connectionState: ConnectionState,
    isUsbHostSupported: Boolean,
    settings: ScanSettings,
    isBusy: Boolean,
    onCheckUsb: () -> Unit,
    onRequestPermission: (String?) -> Unit,
    onStartScan: () -> Unit,
    onCancelScan: () -> Unit,
    onImportImage: () -> Unit,
    onOpenDeviceTab: () -> Unit,
    onColorModeChange: (ColorMode) -> Unit,
    onDpiChange: (Int) -> Unit,
    onPresetChange: (PagePreset) -> Unit,
    onCropChange: (NormalizedCropRect) -> Unit,
    onFormatChange: (OutputFormat) -> Unit,
    onQualityChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = isSystemInDarkTheme()
    val scrollState = rememberScrollState()

    val readyCaps = (connectionState as? ConnectionState.Ready)?.capabilities
    val maxW = readyCaps?.maxWidthInches ?: HpUsbConstants.DEFAULT_MAX_WIDTH_INCHES
    val maxH = readyCaps?.maxHeightInches ?: HpUsbConstants.DEFAULT_MAX_HEIGHT_INCHES
    val availableDpis = readyCaps?.supportedDpis ?: listOf(75, 150, 200, 300, 600, 1200)
    val isScanning = connectionState is ConnectionState.Scanning
    val scanProgress = (connectionState as? ConnectionState.Scanning)?.progressFraction ?: 0f

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(modifier = Modifier.height(4.dp))

            // Top Editorial Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = "HP Deskjet 1050 • USB OTG Flatbed",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = onCheckUsb,
                    modifier = Modifier.testTag("refresh_usb_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = "Refresh USB devices",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            // USB Connection Hero Card
            UsbStatusHeroCard(
                connectionState = connectionState,
                isUsbHostSupported = isUsbHostSupported,
                isDark = isDark,
                onCheckUsb = onCheckUsb,
                onRequestPermission = { onRequestPermission(null) },
                onOpenDeviceTab = onOpenDeviceTab,
            )

            // Primary Action Bar (Scan / Grant / Check + Import Page)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (connectionState) {
                    is ConnectionState.Ready -> {
                        Button(
                            onClick = onStartScan,
                            enabled = !isBusy,
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(vertical = 14.dp, horizontal = 18.dp),
                            modifier = Modifier
                                .weight(1.4f)
                                .testTag("start_usb_scan_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Scanner,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.action_start_scan),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    is ConnectionState.Scanning -> {
                        Button(
                            onClick = onCancelScan,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(vertical = 14.dp, horizontal = 18.dp),
                            modifier = Modifier
                                .weight(1.4f)
                                .testTag("cancel_usb_scan_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = stringResource(R.string.action_cancel_scan))
                        }
                    }
                    is ConnectionState.PermissionRequired -> {
                        Button(
                            onClick = { onRequestPermission(connectionState.device.deviceName) },
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(vertical = 14.dp, horizontal = 18.dp),
                            modifier = Modifier
                                .weight(1.4f)
                                .testTag("grant_usb_permission_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Key,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = stringResource(R.string.action_grant_permission))
                        }
                    }
                    else -> {
                        Button(
                            onClick = onCheckUsb,
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(vertical = 14.dp, horizontal = 18.dp),
                            modifier = Modifier
                                .weight(1.4f)
                                .testTag("check_usb_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Usb,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.action_check_usb),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = onImportImage,
                    enabled = !isBusy && !isScanning,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(vertical = 14.dp, horizontal = 14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("import_image_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.AddPhotoAlternate,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_import_page),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Live Scanning Progress Banner
            AnimatedVisibility(
                visible = connectionState is ConnectionState.Scanning,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                if (connectionState is ConnectionState.Scanning) {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = connectionState.statusMessage,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                                Text(
                                    text = "${(connectionState.progressFraction * 100).roundToInt()}% • ${formatBytes(connectionState.bytesReceived)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                            LinearProgressIndicator(
                                progress = { connectionState.progressFraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(6.dp)),
                            )
                        }
                    }
                }
            }

            // Interactive Flatbed Platen Preview + Settings Section
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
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
                            Icon(
                                imageVector = Icons.Filled.CropFree,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Flatbed Scan Area",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        val areaW = settings.cropRect.widthFraction * maxW
                        val areaH = settings.cropRect.heightFraction * maxH
                        Text(
                            text = String.format(Locale.US, "%.1f\" × %.1f\"", areaW, areaH),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        // Left: interactive platen bed
                        FlatbedPreviewCanvas(
                            cropRect = settings.cropRect,
                            preset = settings.preset,
                            maxWidthInches = maxW,
                            maxHeightInches = maxH,
                            isScanning = isScanning,
                            scanProgress = scanProgress,
                            onCropChanged = onCropChange,
                            modifier = Modifier.weight(0.95f),
                        )

                        // Right: Quick spec readout & page presets
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Page Size",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            PagePreset.entries.forEach { preset ->
                                val selected = settings.preset == preset
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { onPresetChange(preset) }
                                        .testTag("preset_${preset.name.lowercase()}"),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = preset.label,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                            else MaterialTheme.colorScheme.onSurface,
                                        )
                                        if (preset != PagePreset.CUSTOM) {
                                            Text(
                                                text = String.format(Locale.US, "%.1f×%.1f", preset.widthInches, preset.heightInches),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                            Text(
                                text = "Drag corners on the glass bed to crop freely.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // Scan Quality & Format Card
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "Scan Parameters",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }

                    // Color Mode segmented pills
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Color Mode",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ColorMode.entries.forEach { mode ->
                                val selected = settings.colorMode == mode
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { onColorModeChange(mode) }
                                        .testTag("color_mode_${mode.name.lowercase()}"),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = mode.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (selected) MaterialTheme.colorScheme.onPrimary
                                            else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // DPI Resolution chips
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "Optical Resolution",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "${settings.dpi} DPI",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            availableDpis.forEach { dpi ->
                                val selected = settings.dpi == dpi
                                FilterChip(
                                    selected = selected,
                                    onClick = { onDpiChange(dpi) },
                                    label = {
                                        Text(
                                            text = "$dpi",
                                            fontFamily = JetBrainsMono,
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    ),
                                    modifier = Modifier.testTag("dpi_$dpi"),
                                )
                            }
                        }
                    }

                    // Output Format
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Output Format",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutputFormat.entries.forEach { fmt ->
                                val selected = settings.outputFormat == fmt
                                FilterChip(
                                    selected = selected,
                                    onClick = { onFormatChange(fmt) },
                                    label = { Text(fmt.label) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("format_${fmt.name.lowercase()}"),
                                )
                            }
                        }
                    }

                    // Compression quality slider (for PDF/JPEG)
                    if (settings.outputFormat != OutputFormat.PNG) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "Image Quality",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "${settings.jpegQuality}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Slider(
                                value = settings.jpegQuality.toFloat(),
                                onValueChange = { onQualityChange(it.roundToInt()) },
                                valueRange = 50f..100f,
                                modifier = Modifier.testTag("quality_slider"),
                            )
                        }
                    }
                }
            }

            // Helpful tip footer for HP Deskjet 1050 OTG setup
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenDeviceTab() },
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "USB-Only Setup Tip",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = "Connect a USB-A to USB-B printer cable through a USB-OTG adapter. Tap to view live hardware diagnostics.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun UsbStatusHeroCard(
    connectionState: ConnectionState,
    isUsbHostSupported: Boolean,
    isDark: Boolean,
    onCheckUsb: () -> Unit,
    onRequestPermission: () -> Unit,
    onOpenDeviceTab: () -> Unit,
) {
    val readyGreen = if (isDark) StatusReadyGreenDark else StatusReadyGreen
    val warnAmber = if (isDark) StatusWarningAmberDark else StatusWarningAmber

    val statusLabel: String
    val statusSub: String
    val dotColor: Color
    val badgeIcon = when (connectionState) {
        is ConnectionState.Ready -> {
            statusLabel = stringResource(R.string.status_ready)
            statusSub = "${connectionState.capabilities.modelName} • ${connectionState.device.vidPidHex} • ${connectionState.scannerStatus}"
            dotColor = readyGreen
            Icons.Filled.CheckCircle
        }
        is ConnectionState.Scanning -> {
            statusLabel = stringResource(R.string.status_scanning)
            statusSub = "${connectionState.device.displayTitle} • ${connectionState.device.vidPidHex}"
            dotColor = MaterialTheme.colorScheme.primary
            Icons.Filled.Scanner
        }
        is ConnectionState.Connecting -> {
            statusLabel = stringResource(R.string.status_connecting)
            statusSub = connectionState.stage
            dotColor = warnAmber
            Icons.Filled.Usb
        }
        is ConnectionState.PermissionRequired -> {
            statusLabel = stringResource(R.string.status_permission_needed)
            statusSub = "${connectionState.device.displayTitle} [${connectionState.device.vidPidHex}] detected"
            dotColor = warnAmber
            Icons.Filled.Key
        }
        is ConnectionState.Error -> {
            statusLabel = connectionState.message
            statusSub = connectionState.details
            dotColor = MaterialTheme.colorScheme.error
            Icons.Filled.ErrorOutline
        }
        ConnectionState.Disconnected -> {
            statusLabel = stringResource(R.string.status_disconnected)
            statusSub = if (isUsbHostSupported) {
                "Attach HP Deskjet 1050 (03F0:8911) with USB OTG"
            } else {
                "USB Host feature not reported on this device"
            }
            dotColor = MaterialTheme.colorScheme.onSurfaceVariant
            Icons.Filled.UsbOff
        }
    }

    val showHeroArtwork = connectionState is ConnectionState.Disconnected ||
        connectionState is ConnectionState.PermissionRequired

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                when (connectionState) {
                    is ConnectionState.PermissionRequired -> onRequestPermission()
                    ConnectionState.Disconnected -> onCheckUsb()
                    else -> onOpenDeviceTab()
                }
            }
            .semantics { contentDescription = "$statusLabel. $statusSub" },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (showHeroArtwork) {
                val previewPainter = if (LocalInspectionMode.current) {
                    painterResource(R.drawable.img_usb_scanner_hero)
                } else null
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 7.5f),
                ) {
                    AsyncImage(
                        model = R.drawable.img_usb_scanner_hero,
                        contentDescription = stringResource(R.string.usb_hero_content_desc),
                        placeholder = previewPainter,
                        error = previewPainter,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    // Status pill floating top-left over the hero studio photo
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(12.dp)
                            .border(
                                width = 1.dp,
                                color = dotColor.copy(alpha = 0.35f),
                                shape = RoundedCornerShape(50),
                            ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .background(dotColor, CircleShape),
                            )
                            Text(
                                text = if (connectionState is ConnectionState.PermissionRequired) "DETECTED" else "OFFLINE",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = dotColor.copy(alpha = 0.14f),
                    modifier = Modifier.size(46.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (connectionState is ConnectionState.Connecting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.5.dp,
                                color = dotColor,
                            )
                        } else {
                            Icon(
                                imageVector = badgeIcon,
                                contentDescription = null,
                                tint = dotColor,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = statusSub,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
