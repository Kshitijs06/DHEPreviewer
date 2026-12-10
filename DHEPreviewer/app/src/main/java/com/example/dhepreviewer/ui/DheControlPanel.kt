package com.example.dhepreviewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.dhepreviewer.model.DheDesign
import com.example.dhepreviewer.ui.theme.DheColors
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DheControlPanel(
    design: DheDesign,
    showJumps: Boolean,
    showSequins: Boolean,
    progress: Float,
    onToggleJumps: () -> Unit,
    onToggleSequins: () -> Unit,
    onResetView: () -> Unit,
    onExportDst: () -> Unit,
    onProgressChange: (Float) -> Unit
) {
    val hasStitches = design.stitches.isNotEmpty()
    var selectedSwatchIdx by remember(design) { mutableIntStateOf(0) }

    Surface(
        color = DheColors.PanelSurface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                StatChip(
                    "Header Extents",
                    "${design.headerWidthUnits} × ${design.headerHeightUnits}"
                )
                StatChip("Colors", "${design.colorCount}")
                StatChip("Payload", "${design.streamByteLength} B")
            }

            if (hasStitches) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    StatChip(
                        "Bounds",
                        String.format(
                            Locale.US,
                            "%.1f×%.1f mm",
                            design.bounds.widthMm,
                            design.bounds.heightMm
                        )
                    )
                    StatChip("Stitches", "${design.normalStitchCount}")
                    StatChip("Jumps", "${design.jumpCount}")
                    StatChip("Sequins", "${design.specialCount}")
                }
            }

            if (design.palette.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                val clampedIdx = selectedSwatchIdx.coerceIn(0, design.palette.lastIndex)
                val selectedColor = design.palette[clampedIdx]
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Extracted Palette (${design.palette.size})",
                        fontSize = 11.sp,
                        color = DheColors.MutedText
                    )
                    Text(
                        text = "#${clampedIdx + 1}  ${formatHex(selectedColor)}",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Color.White
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(design.palette) { index, swatchColor ->
                        val isSelected = index == clampedIdx
                        val borderColor = if (isSelected) {
                            Color.White
                        } else {
                            Color.White.copy(alpha = 0.25f)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(DheColors.CanvasBackground)
                                .border(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = borderColor,
                                    shape = RoundedCornerShape(8.dp)
                                )
                                .clickable { selectedSwatchIdx = index }
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .background(swatchColor)
                                    .border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape)
                            )
                            Column {
                                Text(
                                    text = "#${index + 1}",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                                Text(
                                    text = formatHex(swatchColor),
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = DheColors.SubtitleText
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = showJumps,
                    onClick = onToggleJumps,
                    enabled = hasStitches,
                    label = { Text("Jumps") }
                )
                FilterChip(
                    selected = showSequins,
                    onClick = onToggleSequins,
                    enabled = hasStitches,
                    label = { Text("Sequins") }
                )
                OutlinedButton(
                    onClick = onResetView,
                    enabled = hasStitches
                ) {
                    Text("Reset View")
                }
                Button(
                    onClick = onExportDst,
                    enabled = hasStitches
                ) {
                    Text("Export .DST")
                }
            }

            if (hasStitches) {
                Slider(
                    value = progress,
                    onValueChange = onProgressChange,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private fun formatHex(color: Color): String {
    val rgb = color.toArgb() and 0xFFFFFF
    return String.format(Locale.US, "#%06X", rgb)
}

@Composable
private fun StatChip(label: String, value: String) {
    Column {
        Text(label, fontSize = 11.sp, color = DheColors.MutedText)
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
    }
}
