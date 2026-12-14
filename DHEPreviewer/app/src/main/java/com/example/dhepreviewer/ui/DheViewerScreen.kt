package com.example.dhepreviewer.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.dhepreviewer.data.RecentDesignEntry
import com.example.dhepreviewer.data.StudioPreferences
import com.example.dhepreviewer.model.DecodeConfidence
import com.example.dhepreviewer.model.DecodeReport
import com.example.dhepreviewer.model.DesignFormat
import com.example.dhepreviewer.model.DheDesign
import com.example.dhepreviewer.model.UnrecognizedDheException
import com.example.dhepreviewer.parser.EmbroideryParser
import com.example.dhepreviewer.ui.theme.AppThemeMode
import com.example.dhepreviewer.ui.theme.CanvasBgMode
import com.example.dhepreviewer.ui.theme.DheTheme
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DheViewerScreen(
    initialUri: Uri? = null,
    reloadToken: Int = 0,
    prefs: StudioPreferences? = null,
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    onThemeModeChange: (AppThemeMode) -> Unit = {}
) {
    val context = LocalContext.current
    val store = remember(context, prefs) { prefs ?: StudioPreferences(context) }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val themeColors = DheTheme.colors

    var design by remember { mutableStateOf<DheDesign?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var diagnosticReportText by remember { mutableStateOf<String?>(null) }
    var recents by remember { mutableStateOf(store.loadRecents()) }
    var canvasBgMode by remember { mutableStateOf(store.loadCanvasBgMode()) }

    var scale by remember { mutableFloatStateOf(4f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    var showJumps by remember { mutableStateOf(false) }
    var showSequins by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(1f) }
    var showInsightsSheet by remember { mutableStateOf(false) }
    var showDecodeDetailsSheet by remember { mutableStateOf(false) }

    val canvasDark = when (canvasBgMode) {
        CanvasBgMode.AUTO -> themeColors.isDark
        CanvasBgMode.DARK -> true
        CanvasBgMode.LIGHT -> false
    }

    suspend fun loadUri(uri: Uri, fallbackName: String? = null) {
        var loadedName = fallbackName ?: "design.dhe"
        var loadedSize = 0
        var headHex = ""
        try {
            val parsed = withContext(Dispatchers.IO) {
                val fileName = resolveFileName(context, uri, fallbackName)
                loadedName = fileName
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("Unable to read file stream.")
                loadedSize = bytes.size
                headHex = EmbroideryParser.formatDiagnosticHeadHex(fileName, bytes)
                EmbroideryParser.parseWithReport(fileName, bytes)
            }
            design = parsed
            errorMsg = null
            diagnosticReportText = null
            progress = 1f
            scale = 4f
            panOffset = Offset.Zero
            showInsightsSheet = false
            showDecodeDetailsSheet = false
            recents = store.recordOpened(uri.toString(), parsed)
        } catch (e: UnrecognizedDheException) {
            diagnosticReportText = buildDiagnosticReportText(
                fileName = loadedName,
                fileSize = loadedSize,
                headHex = headHex,
                stage = e.stage,
                reason = e.reason,
                report = e.report
            )
            errorMsg = "Could not recognize '$loadedName' (${e.stage}): ${e.reason}"
        } catch (e: Exception) {
            diagnosticReportText = null
            errorMsg = if (fallbackName != null) {
                "Unable to re-open $fallbackName. Open it again using 'Open embroidery file'."
            } else {
                e.message ?: "Failed to parse embroidery file"
            }
        }
    }

    LaunchedEffect(initialUri, reloadToken) {
        if (initialUri != null) loadUri(initialUri)
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                // Non-persistable URI grants still work for the active session.
            }
            scope.launch { loadUri(uri) }
        }
    }

    fun navigateHome() {
        showInsightsSheet = false
        showDecodeDetailsSheet = false
        design = null
        errorMsg = null
        diagnosticReportText = null
    }

    fun openRecentEntry(entry: RecentDesignEntry) {
        scope.launch {
            drawerState.close()
            loadUri(Uri.parse(entry.uri), fallbackName = entry.fileName)
        }
    }

    BackHandler(enabled = showInsightsSheet || drawerState.isOpen || design != null) {
        when {
            showInsightsSheet -> showInsightsSheet = false
            drawerState.isOpen -> scope.launch { drawerState.close() }
            design != null -> navigateHome()
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = design == null,
        drawerContent = {
            AppOptionsDrawerContent(
                hasActiveDesign = design != null,
                themeMode = themeMode,
                canvasBgMode = canvasBgMode,
                recents = recents,
                onNavigateHome = {
                    scope.launch { drawerState.close() }
                    navigateHome()
                },
                onOpenFile = {
                    scope.launch { drawerState.close() }
                    filePicker.launch(arrayOf("*/*"))
                },
                onThemeModeChange = onThemeModeChange,
                onCanvasBgModeChange = { nextBg ->
                    canvasBgMode = nextBg
                    store.saveCanvasBgMode(nextBg)
                },
                onOpenRecent = ::openRecentEntry,
                onClearRecents = { recents = store.clearRecents() }
            )
        }
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(
                            onClick = { scope.launch { drawerState.open() } },
                            modifier = Modifier.semantics {
                                contentDescription = "App menu and options"
                            }
                        ) {
                            HamburgerMenuIcon(tint = themeColors.primaryText)
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = "DHE Studio",
                                fontWeight = FontWeight.Bold,
                                color = themeColors.primaryText
                            )
                            design?.let { d ->
                                Text(
                                    text = d.fileName,
                                    fontSize = 12.sp,
                                    color = themeColors.subtitleText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    },
                    actions = {
                        if (design != null) {
                            IconButton(
                                onClick = {
                                    val nextBg = if (canvasDark) CanvasBgMode.LIGHT else CanvasBgMode.DARK
                                    canvasBgMode = nextBg
                                    store.saveCanvasBgMode(nextBg)
                                },
                                modifier = Modifier.semantics {
                                    contentDescription = "Toggle canvas dark or light background"
                                }
                            ) {
                                ContrastModeIcon(isDark = canvasDark, tint = themeColors.primaryText)
                            }
                            IconButton(
                                onClick = { showInsightsSheet = !showInsightsSheet },
                                modifier = Modifier.semantics {
                                    contentDescription = "Design insights and controls"
                                }
                            ) {
                                InsightsIcon(tint = themeColors.primaryText)
                            }
                        } else {
                            IconButton(
                                onClick = {
                                    val nextTheme = if (themeColors.isDark) AppThemeMode.LIGHT else AppThemeMode.DARK
                                    onThemeModeChange(nextTheme)
                                },
                                modifier = Modifier.semantics {
                                    contentDescription = "Toggle dark or light theme"
                                }
                            ) {
                                ContrastModeIcon(isDark = themeColors.isDark, tint = themeColors.primaryText)
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = themeColors.panelSurface,
                        titleContentColor = themeColors.primaryText
                    )
                )
            },
            containerColor = themeColors.canvasBackground
        ) { padding ->
            val activeDesign = design
            if (activeDesign == null) {
                HomeScreen(
                    recents = recents,
                    errorMsg = errorMsg,
                    diagnosticReportText = diagnosticReportText,
                    onShareDiagnostic = {
                        diagnosticReportText?.let { reportText ->
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "DHE Studio diagnostic report")
                                putExtra(Intent.EXTRA_TEXT, reportText)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "Share diagnostic report"))
                        }
                    },
                    onOpenFile = { filePicker.launch(arrayOf("*/*")) },
                    onOpenRecent = ::openRecentEntry,
                    onRemoveRecent = { entry -> recents = store.removeRecent(entry.uri) },
                    onClearRecents = { recents = store.clearRecents() },
                    modifier = Modifier.padding(padding)
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                ) {
                    DheStitchCanvas(
                        design = activeDesign,
                        scale = scale,
                        panOffset = panOffset,
                        showJumps = showJumps,
                        showSequins = showSequins,
                        progress = progress,
                        canvasDark = canvasDark,
                        onTransform = { nextScale, nextPanOffset ->
                            scale = nextScale
                            panOffset = nextPanOffset
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    activeDesign.calibrationWarning?.let { warning ->
                        Surface(
                            color = themeColors.panelSurface.copy(alpha = 0.92f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, themeColors.sequinGold.copy(alpha = 0.65f)),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Low confidence: $warning",
                                    color = themeColors.sequinGold,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = { showDecodeDetailsSheet = true },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                ) {
                                    Text("Decode details", fontSize = 11.sp)
                                }
                            }
                        }
                    }

                    if (errorMsg != null) {
                        Text(
                            text = errorMsg!!,
                            color = themeColors.errorText,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(16.dp)
                        )
                    }
                }

                if (showInsightsSheet) {
                    ModalBottomSheet(
                        onDismissRequest = { showInsightsSheet = false },
                        sheetState = sheetState,
                        containerColor = themeColors.panelSurface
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
                                onProgressChange = { progress = it },
                                onShowDecodeDetails = {
                                    showInsightsSheet = false
                                    showDecodeDetailsSheet = true
                                }
                            )
                        }
                    }
                }

                if (showDecodeDetailsSheet) {
                    ModalBottomSheet(
                        onDismissRequest = { showDecodeDetailsSheet = false },
                        sheetState = sheetState,
                        containerColor = themeColors.panelSurface
                    ) {
                        DecodeDetailsSheetContent(
                            report = activeDesign.report,
                            format = activeDesign.format
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppOptionsDrawerContent(
    hasActiveDesign: Boolean,
    themeMode: AppThemeMode,
    canvasBgMode: CanvasBgMode,
    recents: List<RecentDesignEntry>,
    onNavigateHome: () -> Unit,
    onOpenFile: () -> Unit,
    onThemeModeChange: (AppThemeMode) -> Unit,
    onCanvasBgModeChange: (CanvasBgMode) -> Unit,
    onOpenRecent: (RecentDesignEntry) -> Unit,
    onClearRecents: () -> Unit
) {
    val colors = DheTheme.colors
    ModalDrawerSheet(
        drawerContainerColor = colors.panelSurface,
        modifier = Modifier.width(300.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                Text(
                    text = "DHE Studio",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.primaryText
                )
                Text(
                    text = "App options & recents",
                    fontSize = 12.sp,
                    color = colors.subtitleText
                )
            }

            NavigationDrawerItem(
                label = { Text("Home & Recents") },
                icon = { HomeNavIcon(tint = colors.primaryText) },
                selected = !hasActiveDesign,
                onClick = onNavigateHome
            )

            NavigationDrawerItem(
                label = { Text("Open embroidery file") },
                icon = { OpenFileIcon(tint = colors.primaryText) },
                selected = false,
                onClick = onOpenFile
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 4.dp),
                color = colors.borderSubtle
            )

            Column(
                modifier = Modifier.padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "App Theme",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.mutedText
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = themeMode == mode,
                            onClick = { onThemeModeChange(mode) },
                            label = { Text(mode.label, fontSize = 12.sp) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "Canvas Background",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.mutedText
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CanvasBgMode.entries.forEach { mode ->
                        FilterChip(
                            selected = canvasBgMode == mode,
                            onClick = { onCanvasBgModeChange(mode) },
                            label = { Text(mode.label, fontSize = 12.sp) }
                        )
                    }
                }
            }

            if (recents.isNotEmpty()) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 4.dp),
                    color = colors.borderSubtle
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Recent Files",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.mutedText
                    )
                    TextButton(onClick = onClearRecents) {
                        Text("Clear", fontSize = 12.sp)
                    }
                }
                recents.take(5).forEach { entry ->
                    NavigationDrawerItem(
                        label = {
                            Text(
                                text = entry.fileName,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = 13.sp
                            )
                        },
                        selected = false,
                        onClick = { onOpenRecent(entry) }
                    )
                }
            }
        }
    }
}

private fun resolveFileName(
    context: Context,
    uri: Uri,
    fallbackName: String? = null
): String {
    val queriedName = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (cursor.moveToFirst() && idx >= 0) cursor.getString(idx) else null
    }
    return queriedName
        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: fallbackName
        ?: "design.dhe"
}

@Composable
private fun DecodeDetailsSheetContent(report: DecodeReport, format: DesignFormat) {
    val colors = DheTheme.colors
    val confidenceLabel = when (val conf = report.confidence) {
        DecodeConfidence.Verified -> "Verified"
        is DecodeConfidence.LowConfidence -> "LowConfidence (${conf.reasons.size} warning${if (conf.reasons.size == 1) "" else "s"})"
        is DecodeConfidence.Unrecognized -> "Unrecognized (${conf.stage})"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "Decode details",
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = colors.primaryText
        )
        Text(
            text = "Confidence: $confidenceLabel",
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (report.confidence == DecodeConfidence.Verified) colors.primaryText else colors.sequinGold
        )
        when (val conf = report.confidence) {
            is DecodeConfidence.LowConfidence -> conf.reasons.forEach { reason ->
                Text("• $reason", fontSize = 12.sp, color = colors.subtitleText)
            }
            is DecodeConfidence.Unrecognized -> Text(
                text = "• ${conf.reason}",
                fontSize = 12.sp,
                color = colors.errorText
            )
            DecodeConfidence.Verified -> Unit
        }
        HorizontalDivider(color = colors.borderSubtle)
        DetailRow("Format", format.extension.uppercase())
        DetailRow("Stream start", "0x${report.streamStartOffset.toString(16).uppercase()}")
        DetailRow("Records decoded", "${report.recordsDecoded} / ${report.totalRecords}")
        DetailRow("End run detected", "${report.hasEndRun}")
        if (format != DesignFormat.DHP) {
            DetailRow("Phase checksum", report.biasPhaseChecksumPassed?.toString() ?: "N/A (no end run)")
            DetailRow("Alternation rate", String.format(Locale.US, "%.4f", report.alternationRate))
            DetailRow("Outside 0..109", String.format(Locale.US, "%.4f%%", report.coordsOutsideAlphabetShare * 100f))
            DetailRow("Stitches > 12.1 mm", String.format(Locale.US, "%.4f%%", report.longStitchesOver12_1MmShare * 100f))
            DetailRow("Direction margin", String.format(Locale.US, "%.2fx", report.directionMargin))
            DetailRow(
                "Long offsets calibrated",
                if (report.longOffsetsCalibrated) "true (A=${report.longSubA}, B=${report.longSubB})" else "false"
            )
        }
        report.formatMetrics.forEach { (label, value) -> DetailRow(label, value) }
        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    val colors = DheTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 12.sp, color = colors.mutedText)
        Text(value, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = colors.primaryText)
    }
}

private fun buildDiagnosticReportText(
    fileName: String,
    fileSize: Int,
    headHex: String,
    stage: String,
    reason: String,
    report: DecodeReport?
): String = buildString {
    appendLine("DHE Studio Diagnostic Report")
    appendLine("File: $fileName")
    appendLine("File size: $fileSize bytes")
    appendLine("Failed stage: $stage")
    appendLine("Reason: $reason")
    appendLine("Diagnostic head bytes (max 96B): $headHex")
    if (report != null) {
        appendLine("DecodeReport:")
        appendLine("  streamStartOffset=0x${report.streamStartOffset.toString(16)}")
        appendLine("  hasEndRun=${report.hasEndRun}, checksum=${report.biasPhaseChecksumPassed}")
        appendLine("  alternationRate=${report.alternationRate}, directionMargin=${report.directionMargin}")
        appendLine("  coordsOutsideAlphabetShare=${report.coordsOutsideAlphabetShare}")
        appendLine("  longStitchesOver12_1MmShare=${report.longStitchesOver12_1MmShare}")
        appendLine("  longOffsetsCalibrated=${report.longOffsetsCalibrated} (subA=${report.longSubA}, subB=${report.longSubB})")
        appendLine("  recordsDecoded=${report.recordsDecoded}/${report.totalRecords}")
    }
}
