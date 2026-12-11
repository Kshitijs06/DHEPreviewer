package com.example.dhepreviewer.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.dhepreviewer.model.DheDesign
import com.example.dhepreviewer.parser.DheParser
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
    var showSequins by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(1f) }
    var showInsightsSheet by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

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

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    val hasDesign = design != null
                    IconButton(
                        onClick = { showInsightsSheet = !showInsightsSheet },
                        enabled = hasDesign,
                        modifier = Modifier.semantics {
                            contentDescription = "Insights and options"
                        }
                    ) {
                        val iconTint = if (hasDesign) Color.White else Color.White.copy(alpha = 0.35f)
                        Canvas(modifier = Modifier.size(22.dp)) {
                            val stroke = 2.2.dp.toPx()
                            val xStart = size.width * 0.12f
                            val xEnd = size.width * 0.88f
                            for (fraction in floatArrayOf(0.24f, 0.5f, 0.76f)) {
                                val y = size.height * fraction
                                drawLine(
                                    color = iconTint,
                                    start = Offset(xStart, y),
                                    end = Offset(xEnd, y),
                                    strokeWidth = stroke,
                                    cap = StrokeCap.Round
                                )
                            }
                        }
                    }
                },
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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            DheStitchCanvas(
                design = design,
                scale = scale,
                panOffset = panOffset,
                showJumps = showJumps,
                showSequins = showSequins,
                progress = progress,
                onTransform = { nextScale, nextPanOffset ->
                    scale = nextScale
                    panOffset = nextPanOffset
                },
                modifier = Modifier.fillMaxSize()
            )

            if (errorMsg != null) {
                Text(
                    text = errorMsg!!,
                    color = DheColors.ErrorText,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(16.dp)
                )
            }
        }

        val activeDesign = design
        if (showInsightsSheet && activeDesign != null) {
            ModalBottomSheet(
                onDismissRequest = { showInsightsSheet = false },
                sheetState = sheetState,
                containerColor = DheColors.PanelSurface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    DheControlPanel(
                        design = activeDesign,
                        showJumps = showJumps,
                        showSequins = showSequins,
                        progress = progress,
                        onToggleJumps = { showJumps = !showJumps },
                        onToggleSequins = { showSequins = !showSequins },
                        onResetView = {
                            scale = 4f
                            panOffset = Offset.Zero
                            showInsightsSheet = false
                        },
                        onProgressChange = { progress = it }
                    )
                }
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
