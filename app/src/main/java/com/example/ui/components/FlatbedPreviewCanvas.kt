package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.example.ui.theme.StatusScanBeam
import com.example.usb.NormalizedCropRect
import com.example.usb.PagePreset
import kotlin.math.abs

/**
 * Interactive HP Deskjet 1050 flatbed platen preview bed.
 * Displays inch ruler guides, active crop region with corner handles (draggable for custom crop),
 * and an animated cyan optical scan-bar sweep during active USB scanning.
 */
@Composable
fun FlatbedPreviewCanvas(
    cropRect: NormalizedCropRect,
    preset: PagePreset,
    maxWidthInches: Float,
    maxHeightInches: Float,
    isScanning: Boolean,
    scanProgress: Float,
    onCropChanged: (NormalizedCropRect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val surfaceHigh = MaterialTheme.colorScheme.surfaceContainerHigh
    val glassColor = MaterialTheme.colorScheme.surfaceContainerLowest
    val borderColor = MaterialTheme.colorScheme.outline
    val rulerColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    val accentColor = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface

    val infiniteTransition = rememberInfiniteTransition(label = "scan_lamp")
    val idleShimmer by infiniteTransition.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.18f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Reverse),
        label = "lamp_glow",
    )

    val aspect = (maxWidthInches / maxHeightInches).coerceIn(0.65f, 0.85f)

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = surfaceHigh,
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(aspect),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp),
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(cropRect, isScanning) {
                        if (isScanning) return@pointerInput
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val dx = dragAmount.x / w
                            val dy = dragAmount.y / h
                            val posX = change.position.x / w
                            val posY = change.position.y / h

                            val nearRight = abs(posX - cropRect.right) < 0.16f
                            val nearBottom = abs(posY - cropRect.bottom) < 0.16f
                            val nearLeft = abs(posX - cropRect.left) < 0.16f
                            val nearTop = abs(posY - cropRect.top) < 0.16f

                            val next = when {
                                nearRight && nearBottom -> cropRect.copy(
                                    right = (cropRect.right + dx).coerceIn(cropRect.left + 0.18f, 1f),
                                    bottom = (cropRect.bottom + dy).coerceIn(cropRect.top + 0.18f, 1f),
                                )
                                nearRight -> cropRect.copy(
                                    right = (cropRect.right + dx).coerceIn(cropRect.left + 0.18f, 1f),
                                )
                                nearBottom -> cropRect.copy(
                                    bottom = (cropRect.bottom + dy).coerceIn(cropRect.top + 0.18f, 1f),
                                )
                                nearLeft -> cropRect.copy(
                                    left = (cropRect.left + dx).coerceIn(0f, cropRect.right - 0.18f),
                                )
                                nearTop -> cropRect.copy(
                                    top = (cropRect.top + dy).coerceIn(0f, cropRect.bottom - 0.18f),
                                )
                                else -> {
                                    val cw = cropRect.widthFraction
                                    val ch = cropRect.heightFraction
                                    val newL = (cropRect.left + dx).coerceIn(0f, 1f - cw)
                                    val newT = (cropRect.top + dy).coerceIn(0f, 1f - ch)
                                    NormalizedCropRect(newL, newT, newL + cw, newT + ch)
                                }
                            }
                            onCropChanged(next)
                        }
                    },
            ) {
                val rulerPad = 14.dp.toPx()
                val bedW = size.width - rulerPad
                val bedH = size.height - rulerPad

                // Inch tick rulers along top & left edges
                val totalXInches = maxWidthInches.toInt()
                for (i in 0..totalXInches) {
                    val frac = i / maxWidthInches
                    val x = rulerPad + frac * bedW
                    drawLine(
                        color = rulerColor,
                        start = Offset(x, rulerPad - 7.dp.toPx()),
                        end = Offset(x, rulerPad - 1.dp.toPx()),
                        strokeWidth = 1.2.dp.toPx(),
                    )
                }
                val totalYInches = maxHeightInches.toInt()
                for (i in 0..totalYInches) {
                    val frac = i / maxHeightInches
                    val y = rulerPad + frac * bedH
                    drawLine(
                        color = rulerColor,
                        start = Offset(rulerPad - 7.dp.toPx(), y),
                        end = Offset(rulerPad - 1.dp.toPx(), y),
                        strokeWidth = 1.2.dp.toPx(),
                    )
                }

                // Glass platen bed
                drawRoundRect(
                    color = glassColor,
                    topLeft = Offset(rulerPad, rulerPad),
                    size = Size(bedW, bedH),
                    cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
                )

                // Subtle diagonal optical grid
                val gridStep = 4
                for (g in 1 until gridStep) {
                    val gx = rulerPad + bedW * g / gridStep
                    val gy = rulerPad + bedH * g / gridStep
                    drawLine(
                        color = borderColor.copy(alpha = 0.25f),
                        start = Offset(gx, rulerPad),
                        end = Offset(gx, rulerPad + bedH),
                        strokeWidth = 0.75.dp.toPx(),
                    )
                    drawLine(
                        color = borderColor.copy(alpha = 0.25f),
                        start = Offset(rulerPad, gy),
                        end = Offset(rulerPad + bedW, gy),
                        strokeWidth = 0.75.dp.toPx(),
                    )
                }

                drawRoundRect(
                    color = borderColor.copy(alpha = 0.65f),
                    topLeft = Offset(rulerPad, rulerPad),
                    size = Size(bedW, bedH),
                    cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
                    style = Stroke(width = 1.dp.toPx()),
                )

                // Active crop selection rectangle
                val cLeft = rulerPad + cropRect.left * bedW
                val cTop = rulerPad + cropRect.top * bedH
                val cWidth = cropRect.widthFraction * bedW
                val cHeight = cropRect.heightFraction * bedH

                drawRect(
                    color = accentColor.copy(alpha = if (isScanning) 0.11f else 0.08f),
                    topLeft = Offset(cLeft, cTop),
                    size = Size(cWidth, cHeight),
                )

                drawRect(
                    color = accentColor,
                    topLeft = Offset(cLeft, cTop),
                    size = Size(cWidth, cHeight),
                    style = Stroke(
                        width = 1.8.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 8f), 0f),
                    ),
                )

                // Subtle document alignment corner marks inside crop
                val handleLen = 14.dp.toPx()
                val handleStroke = 3.2.dp.toPx()
                // Top-Left
                drawLine(accentColor, Offset(cLeft, cTop), Offset(cLeft + handleLen, cTop), handleStroke)
                drawLine(accentColor, Offset(cLeft, cTop), Offset(cLeft, cTop + handleLen), handleStroke)
                // Top-Right
                drawLine(accentColor, Offset(cLeft + cWidth, cTop), Offset(cLeft + cWidth - handleLen, cTop), handleStroke)
                drawLine(accentColor, Offset(cLeft + cWidth, cTop), Offset(cLeft + cWidth, cTop + handleLen), handleStroke)
                // Bottom-Left
                drawLine(accentColor, Offset(cLeft, cTop + cHeight), Offset(cLeft + handleLen, cTop + cHeight), handleStroke)
                drawLine(accentColor, Offset(cLeft, cTop + cHeight), Offset(cLeft, cTop + cHeight - handleLen), handleStroke)
                // Bottom-Right (primary drag corner)
                drawLine(accentColor, Offset(cLeft + cWidth, cTop + cHeight), Offset(cLeft + cWidth - handleLen, cTop + cHeight), handleStroke)
                drawLine(accentColor, Offset(cLeft + cWidth, cTop + cHeight), Offset(cLeft + cWidth, cTop + cHeight - handleLen), handleStroke)

                // Small paper corner guide icon at origin (0,0 top-left arrow indicator)
                drawCircle(
                    color = onSurface.copy(alpha = 0.35f),
                    radius = 2.5.dp.toPx(),
                    center = Offset(rulerPad + 6.dp.toPx(), rulerPad + 6.dp.toPx()),
                )

                // Animated cyan optical scan-bar sweep during active USB scan
                if (isScanning) {
                    val beamY = cTop + cHeight * scanProgress.coerceIn(0f, 1f)
                    val scannedH = (beamY - cTop).coerceAtLeast(0f)
                    drawRect(
                        color = StatusScanBeam.copy(alpha = 0.14f),
                        topLeft = Offset(cLeft, cTop),
                        size = Size(cWidth, scannedH),
                    )
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(Color.Transparent, StatusScanBeam.copy(alpha = 0.55f), Color.Transparent),
                            startY = beamY - 22.dp.toPx(),
                            endY = beamY + 22.dp.toPx(),
                        ),
                        topLeft = Offset(cLeft, (beamY - 22.dp.toPx()).coerceAtLeast(cTop)),
                        size = Size(cWidth, 44.dp.toPx()),
                    )
                    drawLine(
                        color = StatusScanBeam,
                        start = Offset(cLeft, beamY),
                        end = Offset(cLeft + cWidth, beamY),
                        strokeWidth = 3.dp.toPx(),
                    )
                } else {
                    // Subtle resting cyan lamp glow at the top carriage edge
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(accentColor.copy(alpha = idleShimmer), Color.Transparent),
                            startY = rulerPad,
                            endY = rulerPad + 28.dp.toPx(),
                        ),
                        topLeft = Offset(rulerPad + 1.dp.toPx(), rulerPad + 1.dp.toPx()),
                        size = Size(bedW - 2.dp.toPx(), 28.dp.toPx()),
                    )
                }
            }
        }
    }
}
