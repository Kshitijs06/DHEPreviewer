package com.example.dhepreviewer.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.dhepreviewer.model.DheDesign
import com.example.dhepreviewer.parser.DheParser
import com.example.dhepreviewer.parser.DstExporter
import com.example.dhepreviewer.ui.theme.DheColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DheViewerScreen(
    initialUri: Uri? = null,
    reloadToken: Int = 0
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var design by remember { mutableStateOf<DheDesign?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var scale by remember { mutableFloatStateOf(4f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    var showJumps by remember { mutableStateOf(false) }
    var showSequins by remember { mutableStateOf(true) }
    var progress by remember { mutableFloatStateOf(1f) }

    suspend fun loadUri(uri: Uri) {
        try {
            val parsed = withContext(Dispatchers.IO) {
                val fileName = resolveFileName(context, uri)
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("Unable to read file stream.")
                DheParser.parse(fileName, bytes)
            }
            design = parsed
            errorMsg = null
            progress = 1f
            scale = 4f
            panOffset = Offset.Zero
        } catch (e: Exception) {
            errorMsg = e.message ?: "Failed to parse .dhe file"
        }
    }

    LaunchedEffect(initialUri, reloadToken) {
        if (initialUri != null) loadUri(initialUri)
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch { loadUri(uri) }
        }
    }

    val dstExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val currentDesign = design ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult

        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val dstBytes = DstExporter.export(currentDesign)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(dstBytes)
                    } ?: throw IllegalStateException("Unable to open output stream for .dst export.")
                }
                snackbarHostState.showSnackbar("Exported ${defaultDstName(currentDesign.fileName)}")
            } catch (e: Exception) {
                snackbarHostState.showSnackbar(e.message ?: "Failed to export .dst file")
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("DHE Studio", fontWeight = FontWeight.Bold)
                        design?.let { d ->
                            Text(
                                text = d.fileName,
                                fontSize = 12.sp,
                                color = DheColors.SubtitleText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                actions = {
                    Button(
                        onClick = { filePicker.launch(arrayOf("*/*")) },
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Text("Open .dhe")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = DheColors.PanelSurface,
                    titleContentColor = Color.White
                )
            )
        },
        containerColor = DheColors.CanvasBackground
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (errorMsg != null) {
                Text(
                    text = errorMsg!!,
                    color = DheColors.ErrorText,
                    modifier = Modifier.padding(16.dp)
                )
            }

            DheStitchCanvas(
                design = design,
                scale = scale,
                panOffset = panOffset,
                showJumps = showJumps,
                showSequins = showSequins,
                progress = progress,
                onTransform = { panDelta, zoomFactor ->
                    scale = (scale * zoomFactor).coerceIn(0.5f, 40f)
                    panOffset += panDelta
                },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )

            design?.let { d ->
                DheControlPanel(
                    design = d,
                    showJumps = showJumps,
                    showSequins = showSequins,
                    progress = progress,
                    onToggleJumps = { showJumps = !showJumps },
                    onToggleSequins = { showSequins = !showSequins },
                    onResetView = {
                        scale = 4f
                        panOffset = Offset.Zero
                    },
                    onExportDst = { dstExportLauncher.launch(defaultDstName(d.fileName)) },
                    onProgressChange = { progress = it }
                )
            }
        }
    }
}

private fun resolveFileName(context: Context, uri: Uri): String {
    val queriedName = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (cursor.moveToFirst() && idx >= 0) cursor.getString(idx) else null
    }
    return queriedName
        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: "design.dhe"
}

private fun defaultDstName(originalName: String): String {
    val base = if (originalName.contains('.')) {
        originalName.substringBeforeLast('.')
    } else {
        originalName
    }.ifBlank { "design" }
    return "$base.dst"
}
