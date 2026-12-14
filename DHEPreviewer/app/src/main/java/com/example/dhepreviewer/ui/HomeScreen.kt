package com.example.dhepreviewer.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.dhepreviewer.data.RecentDesignEntry
import com.example.dhepreviewer.ui.theme.DheTheme
import java.util.Locale

@Composable
internal fun HomeScreen(
    recents: List<RecentDesignEntry>,
    errorMsg: String?,
    diagnosticReportText: String? = null,
    onShareDiagnostic: () -> Unit = {},
    onOpenFile: () -> Unit,
    onOpenRecent: (RecentDesignEntry) -> Unit,
    onRemoveRecent: (RecentDesignEntry) -> Unit,
    onClearRecents: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = DheTheme.colors

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvasBackground),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (errorMsg != null) {
            item {
                Surface(
                    color = colors.errorText.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = errorMsg,
                            color = colors.errorText,
                            fontSize = 13.sp
                        )
                        if (diagnosticReportText != null) {
                            OutlinedButton(
                                onClick = onShareDiagnostic,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text("Share diagnostic report")
                            }
                        }
                    }
                }
            }
        }

        item {
            Surface(
                color = colors.panelSurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Preview Embroidery Designs",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.primaryText
                    )
                    Text(
                        text = "Inspect stitch paths, colors, jump routes, and bounds directly on your device.",
                        fontSize = 13.sp,
                        color = colors.subtitleText
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Button(
                        onClick = onOpenFile,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        OpenFileIcon(tint = MaterialTheme.colorScheme.onPrimary, iconSize = 18.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Open embroidery file")
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Recents",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primaryText
                )
                if (recents.isNotEmpty()) {
                    TextButton(onClick = onClearRecents) {
                        Text("Clear")
                    }
                }
            }
        }

        if (recents.isEmpty()) {
            item {
                Surface(
                    color = colors.panelSurface,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, colors.borderSubtle, RoundedCornerShape(12.dp))
                ) {
                    Text(
                        text = "No recent files yet. Open a .dhe, .dha, or .dhp file and it will appear here.",
                        fontSize = 13.sp,
                        color = colors.mutedText,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(recents, key = { it.uri }) { entry ->
                RecentFileCard(
                    entry = entry,
                    onClick = { onOpenRecent(entry) },
                    onRemove = { onRemoveRecent(entry) }
                )
            }
        }
    }
}

@Composable
private fun RecentFileCard(
    entry: RecentDesignEntry,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    val colors = DheTheme.colors
    val relativeTime = if (entry.openedAtMillis > 0L) {
        DateUtils.getRelativeTimeSpanString(
            entry.openedAtMillis,
            System.currentTimeMillis(),
            DateUtils.MINUTE_IN_MILLIS
        ).toString()
    } else {
        ""
    }
    val summary = String.format(
        Locale.US,
        "%.1f×%.1f mm  •  %,d st  •  %d colors",
        entry.widthMm,
        entry.heightMm,
        entry.normalStitchCount,
        entry.colorCount
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.panelSurface)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = entry.fileName,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = summary,
                fontSize = 12.sp,
                color = colors.subtitleText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (relativeTime.isNotEmpty()) {
                Text(
                    text = "Opened $relativeTime",
                    fontSize = 11.sp,
                    color = colors.mutedText
                )
            }
        }
        IconButton(onClick = onRemove) {
            CloseSmallIcon(tint = colors.mutedText)
        }
    }
}
