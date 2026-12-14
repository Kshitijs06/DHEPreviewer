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
import com.example.dhepreviewer.ui.theme.DheTheme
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
    onProgressChange: (Float) -> Unit,
    onShowDecodeDetails: () -> Unit = {}
) {
    val hasStitches = design.stitches.isNotEmpty()
    var selectedSwatchIdx by remember(design) { mutableIntStateOf(0) }
    val colors = DheTheme.colors

    Surface(
        color = colors.panelSurface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                StatChip(
                    "Size",
                    String.format(
                        Locale.US,
                        "%.1f×%.1f mm",
                        design.bounds.widthMm,
                        design.bounds.heightMm
                    )
                )
                StatChip("Colors", "${design.colorCount}")
                StatChip("Payload", "${design.streamByteLength} B")
            }

            if (hasStitches) {
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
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
                    StatChip("C.Changes", "${design.colorChangeCount}")
                }
            }

            if (design.palette.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                val clampedIdx = selectedSwatchIdx.coerceIn(0, design.palette.lastIndex)
                val selectedColor = design.palette[clampedIdx]
                val selectedPaletteIndex = design.paletteIndices.getOrElse(clampedIdx) { clampedIdx }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Extracted Palette (${design.palette.size})",
                        fontSize = 11.sp,
                        color = colors.mutedText
                    )
                    Text(
                        text = "#${selectedPaletteIndex + 1}  ${formatHex(selectedColor)}",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = colors.primaryText
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(design.palette) { index, swatchColor ->
                        val paletteIndex = design.paletteIndices.getOrElse(index) { index }
                        val isSelected = index == clampedIdx
                        val borderColor = if (isSelected) {
                            colors.primaryText
                        } else {
                            colors.borderSubtle
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.cardSurface)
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
                                    .border(1.dp, colors.borderSubtle, CircleShape)
                            )
                            Column {
                                Text(
                                    text = "#${paletteIndex + 1}",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.primaryText
                                )
                                Text(
                                    text = formatHex(swatchColor),
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = colors.subtitleText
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
                OutlinedButton(
                    onClick = onShowDecodeDetails
                ) {
                    Text("Decode details")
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
    val colors = DheTheme.colors
    Column {
        Text(label, fontSize = 11.sp, color = colors.mutedText)
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.primaryText)
    }
}
