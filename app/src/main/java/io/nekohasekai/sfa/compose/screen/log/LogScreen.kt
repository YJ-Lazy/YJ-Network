package io.nekohasekai.sfa.compose.screen.log

import android.content.ClipData
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import io.nekohasekai.sfa.Application
import io.nekohasekai.sfa.R
import io.nekohasekai.sfa.compat.WindowSizeClassCompat
import io.nekohasekai.sfa.compat.isWidthAtLeastBreakpointCompat
import io.nekohasekai.sfa.compose.component.RemoteControlMenuItems
import io.nekohasekai.sfa.compose.component.rememberRemoteServers
import io.nekohasekai.sfa.compose.theme.LocalStatusColors
import io.nekohasekai.sfa.compose.topbar.LocalScaffoldPadding
import io.nekohasekai.sfa.compose.topbar.OverrideTopBar
import io.nekohasekai.sfa.compose.util.ensureContrast
import io.nekohasekai.sfa.constant.Status
import io.nekohasekai.sfa.utils.RemoteControlManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogScreen(
    serviceStatus: Status = Status.Stopped,
    showStartFab: Boolean = false,
    showStatusBar: Boolean = false,
    title: String? = null,
    viewModel: LogViewerViewModel? = null,
    showPause: Boolean = true,
    showClear: Boolean = true,
    showStatusInfo: Boolean = true,
    emptyMessage: String? = null,
    saveFilePrefix: String = "logs",
    onBack: (() -> Unit)? = null,
) {
    val resolvedViewModel = viewModel ?: viewModel<LogViewModel>()
    val uiState by resolvedViewModel.uiState.collectAsState()
    val context = LocalContext.current
    val windowSizeClass = currentWindowAdaptiveInfo().windowSizeClass
    val isTablet = windowSizeClass.isWidthAtLeastBreakpointCompat(WindowSizeClassCompat.WIDTH_DP_MEDIUM_LOWER_BOUND)
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val resolvedTitle = title ?: stringResource(R.string.title_log)
    val remoteServer by RemoteControlManager.remoteServer.collectAsState()
    val remoteServers by rememberRemoteServers()
    val emptyStateMessage = emptyMessage ?: stringResource(R.string.privilege_settings_hook_logs_empty)

    OverrideTopBar {
        TopAppBar(
            title = {
                Text(resolvedTitle, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            },
            navigationIcon = {
                if (onBack != null) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.content_description_back),
                        )
                    }
                }
            },
            actions = {
                if (!uiState.isSelectionMode) {
                    if (showPause) {
                        IconButton(onClick = { resolvedViewModel.togglePause() }) {
                            Icon(
                                imageVector =
                                if (uiState.isPaused) {
                                    Icons.Default.PlayArrow
                                } else {
                                    Icons.Default.Pause
                                },
                                contentDescription =
                                if (uiState.isPaused) {
                                    stringResource(R.string.content_description_resume_logs)
                                } else {
                                    stringResource(R.string.content_description_pause_logs)
                                },
                            )
                        }
                    }

                    IconButton(onClick = { resolvedViewModel.toggleSearch() }) {
                        Icon(
                            imageVector =
                            if (uiState.isSearchActive) {
                                Icons.Default.ExpandLess
                            } else {
                                Icons.Default.Search
                            },
                            contentDescription =
                            if (uiState.isSearchActive) {
                                stringResource(R.string.content_description_collapse_search)
                            } else {
                                stringResource(R.string.content_description_search_logs)
                            },
                            tint =
                            if (uiState.isSearchActive) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }

                    IconButton(onClick = { resolvedViewModel.toggleOptionsMenu() }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = stringResource(R.string.more_options),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            },
        )
    }

    // Handle back press in selection mode
    androidx.activity.compose.BackHandler(enabled = uiState.isSelectionMode) {
        resolvedViewModel.clearSelection()
    }

    // A tall final entry may still have several lines below the viewport.
    val isAtBottom = !listState.canScrollForward

    // Re-enable auto-scroll when user reaches bottom
    LaunchedEffect(isAtBottom) {
        if (isAtBottom) {
            resolvedViewModel.setAutoScrollEnabled(true)
        }
    }

    // Detect user manual scroll to disable auto-scroll
    LaunchedEffect(listState) {
        var dragStartIndex: Int? = null
        var dragStartOffset: Int? = null

        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> {
                    dragStartIndex = listState.firstVisibleItemIndex
                    dragStartOffset = listState.firstVisibleItemScrollOffset
                }
                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    if (dragStartIndex != null && dragStartOffset != null) {
                        val currentIndex = listState.firstVisibleItemIndex
                        val currentOffset = listState.firstVisibleItemScrollOffset

                        val scrolledUp =
                            if (dragStartIndex != currentIndex) {
                                dragStartIndex!! > currentIndex
                            } else {
                                dragStartOffset!! > currentOffset
                            }

                        if (scrolledUp) {
                            resolvedViewModel.setAutoScrollEnabled(false)
                        }

                        dragStartIndex = null
                        dragStartOffset = null
                    }
                }
            }
        }
    }

    // Handle scroll to bottom requests from ViewModel
    val scrollToBottomTrigger by resolvedViewModel.scrollToBottomTrigger.collectAsState()
    LaunchedEffect(scrollToBottomTrigger) {
        if (scrollToBottomTrigger > 0 && uiState.logs.isNotEmpty()) {
            // Target the end marker, including when the last message is taller than the list.
            listState.scrollToItem(uiState.logs.size)
        }
    }

    // Update service status in ViewModel
    LaunchedEffect(serviceStatus) {
        if (showStatusInfo) {
            resolvedViewModel.updateServiceStatus(serviceStatus)
        }
    }

    val scaffoldPadding = LocalScaffoldPadding.current
    val phoneBar = showStatusBar && !isTablet
    // Reserve the phone bar once. The parent already applies navigation insets.
    val labelHeight = with(androidx.compose.ui.platform.LocalDensity.current) {
        MaterialTheme.typography.labelLarge.lineHeight.toDp()
    }
    val listInset = if (phoneBar) maxOf(68.dp, labelHeight + 34.dp) else 8.dp
    val floatingInset = when {
        isTablet && (showStartFab || showStatusBar) -> 100.dp
        showStartFab -> 88.dp
        else -> 0.dp
    }

    Box(
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(scaffoldPadding),
        ) {
            // Show selection mode bar
            if (uiState.isSelectionMode) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shadowElevation = 2.dp,
                ) {
                    Row(
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = { resolvedViewModel.clearSelection() }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.content_description_exit_selection_mode),
                                )
                            }
                            Text(
                                text =
                                stringResource(
                                    R.string.selected_count,
                                    uiState.selectedLogIndices.size,
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                        Row {
                            IconButton(
                                onClick = {
                                    val selectedText = resolvedViewModel.getSelectedLogsText()
                                    if (selectedText.isNotEmpty()) {
                                        val clipLabel = resolvedTitle
                                        val clip = ClipData.newPlainText(clipLabel, selectedText)
                                        Application.clipboard.setPrimaryClip(clip)
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.copied_to_clipboard),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                        resolvedViewModel.clearSelection()
                                    }
                                },
                                enabled = uiState.selectedLogIndices.isNotEmpty(),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = stringResource(R.string.content_description_copy_selected),
                                )
                            }
                        }
                    }
                }
            }

            val filtered = uiState.filterLogLevel != LogLevel.Default
            val paused = showPause && uiState.isPaused
            if ((filtered || paused) && !uiState.isSelectionMode) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (paused) {
                        Text(
                            text = stringResource(R.string.yj_logs_paused),
                            modifier = Modifier.background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    if (filtered) {
                        Text(
                            text = stringResource(R.string.filter_label, uiState.filterLogLevel.label),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { resolvedViewModel.setLogLevel(LogLevel.Default) }) {
                            Text(stringResource(R.string.clear_filter))
                        }
                    }
                }
            }

            // Show search bar with animation
            AnimatedVisibility(
                visible = uiState.isSearchActive,
                enter =
                expandVertically(
                    animationSpec = tween(300),
                ) +
                    fadeIn(
                        animationSpec = tween(300),
                    ),
                exit =
                shrinkVertically(
                    animationSpec = tween(300),
                ) +
                    fadeOut(
                        animationSpec = tween(300),
                    ),
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    val focusRequester = remember { FocusRequester() }
                    val focusManager = LocalFocusManager.current

                    LaunchedEffect(Unit) {
                        focusRequester.requestFocus()
                    }

                    OutlinedTextField(
                        value = uiState.searchQuery,
                        shape = RoundedCornerShape(18.dp),
                        onValueChange = { resolvedViewModel.updateSearchQuery(it) },
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 4.dp)
                            .focusRequester(focusRequester),
                        placeholder = { Text(stringResource(R.string.search_logs_placeholder)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = stringResource(R.string.search),
                            )
                        },
                        trailingIcon = {
                            if (uiState.searchQuery.isNotEmpty()) {
                                IconButton(onClick = { resolvedViewModel.updateSearchQuery("") }) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = stringResource(R.string.content_description_clear_search),
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions =
                        KeyboardActions(
                            onSearch = {
                                focusManager.clearFocus()
                            },
                        ),
                    )
                }
            }

            if (uiState.errorMessage != null) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = uiState.errorTitle ?: "Error",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Text(
                            text = uiState.errorMessage ?: "",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else if (uiState.logs.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (filtered || uiState.searchQuery.isNotBlank()) {
                                stringResource(R.string.yj_no_matching_logs)
                            } else if (showStatusInfo) {
                                when {
                                    remoteServer != null && !uiState.isConnected ->
                                        stringResource(R.string.remote_connecting)

                                    remoteServer != null -> stringResource(R.string.status_started)
                                    serviceStatus == Status.Started -> stringResource(R.string.status_started)
                                    serviceStatus == Status.Starting -> stringResource(R.string.status_starting)
                                    serviceStatus == Status.Stopping -> stringResource(R.string.status_stopping)
                                    else -> stringResource(R.string.status_default)
                                }
                            } else {
                                emptyStateMessage
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize()
                        .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = listInset)
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    itemsIndexed(
                        items = uiState.logs,
                        key = { _, log -> log.id },
                    ) { index, log ->
                        LogItem(
                            annotatedString = log.annotatedString,
                            level = log.entry.level,
                            search = uiState.searchQuery,
                            showDivider = index > 0,
                            isSelected = uiState.selectedLogIndices.contains(index),
                            isSelectionMode = uiState.isSelectionMode,
                            onLongClick = {
                                if (!uiState.isSelectionMode) {
                                    resolvedViewModel.toggleSelectionMode()
                                    resolvedViewModel.toggleLogSelection(index)
                                }
                            },
                            onClick = {
                                if (uiState.isSelectionMode) {
                                    resolvedViewModel.toggleLogSelection(index)
                                }
                            },
                        )
                    }
                    item(key = "log-end") { Spacer(Modifier.height(floatingInset + 1.dp)) }
                }
            }
        } // Close Column

        // Options Menu - Material 3 style
        Box(
            modifier =
            Modifier
                .align(Alignment.TopEnd)
                .padding(end = 8.dp),
        ) {
            var expandedLogLevel by remember { mutableStateOf(false) }
            var expandedSave by remember { mutableStateOf(false) }

            // File save launcher (must be outside DropdownMenu)
            val saveFileLauncher =
                rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("text/plain"),
                    onResult = { uri ->
                        if (uri != null) {
                            val logsText = resolvedViewModel.getAllLogsText()
                            coroutineScope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        val output = checkNotNull(context.contentResolver.openOutputStream(uri))
                                        output.use { it.write(logsText.toByteArray()) }
                                    }
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.success_logs_saved),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                } catch (exception: CancellationException) {
                                    throw exception
                                } catch (exception: Exception) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.failed_save_logs, exception.message),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        }
                    },
                )

            DropdownMenu(
                expanded = uiState.isOptionsMenuOpen,
                onDismissRequest = {
                    resolvedViewModel.toggleOptionsMenu()
                    expandedLogLevel = false
                    expandedSave = false
                },
                modifier = Modifier.widthIn(min = 200.dp),
            ) {
                // Log Level section with nested items
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.log_level),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    },
                    onClick = { expandedLogLevel = !expandedLogLevel },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.FilterList,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                    trailingIcon = {
                        Icon(
                            imageVector =
                            if (expandedLogLevel) {
                                Icons.Default.ExpandLess
                            } else {
                                Icons.Default.ExpandMore
                            },
                            contentDescription = null,
                        )
                    },
                )

                // Show log levels inline when expanded
                if (expandedLogLevel) {
                    LogLevel.entries.filter { it.priority > 1 }.forEach { level ->
                        DropdownMenuItem(
                            text = {
                                Text(text = level.label)
                            },
                            onClick = {
                                resolvedViewModel.setLogLevel(level)
                                resolvedViewModel.toggleOptionsMenu()
                                expandedLogLevel = false
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector =
                                    if (uiState.filterLogLevel == level) {
                                        Icons.Default.RadioButtonChecked
                                    } else {
                                        Icons.Default.RadioButtonUnchecked
                                    },
                                    contentDescription =
                                    if (uiState.filterLogLevel == level) {
                                        stringResource(R.string.group_selected_title)
                                    } else {
                                        null
                                    },
                                    tint =
                                    if (uiState.filterLogLevel == level) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.padding(start = 24.dp),
                                )
                            },
                        )
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                }

                // Save section with nested items
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.save),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    },
                    onClick = { expandedSave = !expandedSave },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Save,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                    trailingIcon = {
                        Icon(
                            imageVector =
                            if (expandedSave) {
                                Icons.Default.ExpandLess
                            } else {
                                Icons.Default.ExpandMore
                            },
                            contentDescription = null,
                        )
                    },
                )

                // Show save options inline when expanded
                if (expandedSave) {
                    // Copy to Clipboard
                    DropdownMenuItem(
                        text = {
                            Text(text = stringResource(R.string.save_to_clipboard))
                        },
                        onClick = {
                            val logsText = resolvedViewModel.getAllLogsText()
                            if (logsText.isNotEmpty()) {
                                val clip =
                                    ClipData.newPlainText(resolvedTitle, logsText)
                                Application.clipboard.setPrimaryClip(clip)
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.logs_copied_to_clipboard),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } else {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.no_logs_to_copy),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                            resolvedViewModel.toggleOptionsMenu()
                            expandedSave = false
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 24.dp),
                            )
                        },
                    )

                    // Save to File
                    DropdownMenuItem(
                        text = {
                            Text(text = stringResource(R.string.save_to_file))
                        },
                        onClick = {
                            val timestamp =
                                SimpleDateFormat(
                                    "yyyyMMdd_HHmmss",
                                    Locale.getDefault(),
                                ).format(Date())
                            saveFileLauncher.launch("${saveFilePrefix}_$timestamp.txt")
                            resolvedViewModel.toggleOptionsMenu()
                            expandedSave = false
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Save,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 24.dp),
                            )
                        },
                    )

                    // Share as File
                    DropdownMenuItem(
                        text = {
                            Text(text = stringResource(R.string.menu_share))
                        },
                        onClick = {
                            val logsText = resolvedViewModel.getAllLogsText()
                            if (logsText.isNotEmpty()) {
                                coroutineScope.launch {
                                    try {
                                        val uri = withContext(Dispatchers.IO) {
                                            val logsDir = File(context.cacheDir, "logs").also { it.mkdirs() }
                                            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
                                            val logFile = File(logsDir, "${saveFilePrefix}_$timestamp.txt")
                                            logFile.writeText(logsText)
                                            FileProvider.getUriForFile(context, "${context.packageName}.cache", logFile)
                                        }
                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(
                                            Intent.createChooser(shareIntent, context.getString(R.string.intent_share_logs)),
                                        )
                                    } catch (exception: CancellationException) {
                                        throw exception
                                    } catch (exception: Exception) {
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.failed_share_logs, exception.message),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                            } else {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.no_logs_to_share),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                            resolvedViewModel.toggleOptionsMenu()
                            expandedSave = false
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 24.dp),
                            )
                        },
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                }

                if (showClear) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(R.string.clear_logs),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.error,
                            )
                        },
                        onClick = {
                            resolvedViewModel.requestClearLogs()
                            resolvedViewModel.toggleOptionsMenu()
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        },
                    )
                }

                if (showStatusInfo) {
                    RemoteControlMenuItems(
                        servers = remoteServers,
                        onAction = { resolvedViewModel.toggleOptionsMenu() },
                    )
                }
            }
        }

        // FABs - Hide during selection mode
        val fabBottomPadding = listInset + floatingInset + 8.dp
        val fabEndPadding = if (isTablet) 20.dp else 16.dp
        Column(
            modifier =
            Modifier
                .align(Alignment.BottomEnd)
                .padding(bottom = scaffoldPadding.calculateBottomPadding() + fabBottomPadding, end = fabEndPadding, top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Scroll to bottom FAB
            // Use fade animation on API 23 to avoid OpenGLRenderer crash with scale transforms
            AnimatedVisibility(
                visible = !isAtBottom && !uiState.isSelectionMode && uiState.logs.isNotEmpty(),
                enter = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) scaleIn() else fadeIn(),
                exit = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) scaleOut() else fadeOut(),
            ) {
                FloatingActionButton(
                    onClick = { resolvedViewModel.scrollToBottom() },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.content_description_scroll_to_bottom),
                    )
                }
            }
        }
    } // Close Box that contains Column, Options Menu and FAB
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LogItem(
    annotatedString: AnnotatedString,
    level: LogLevel,
    search: String,
    showDivider: Boolean,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    onLongClick: () -> Unit,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    val background = if (isSelected) colors.primaryContainer else colors.surfaceContainer
    val accent = when (level) {
        LogLevel.PANIC, LogLevel.FATAL, LogLevel.ERROR -> colors.error
        LogLevel.WARNING -> status.medium
        LogLevel.INFO -> status.info
        else -> colors.onSurfaceVariant
    }
    val text = remember(annotatedString, search, background, accent, colors) {
        buildAnnotatedString {
            append(annotatedString.text)
            for (span in annotatedString.spanStyles) {
                val style = if (span.item.color.isSpecified) {
                    span.item.copy(color = span.item.color.ensureContrast(background))
                } else {
                    span.item
                }
                addStyle(style, span.start, span.end)
            }
            // Style the original prefix in place. Other log formats keep their full text.
            val prefix = logPrefix.find(annotatedString.text)
            if (prefix != null) {
                val end = prefix.groupValues[1].length
                addStyle(SpanStyle(color = accent.ensureContrast(background), fontWeight = FontWeight.Bold), 0, end)
                if (prefix.value.length > end) {
                    addStyle(SpanStyle(color = colors.onSurfaceVariant.ensureContrast(background)), end, prefix.value.length)
                }
            }
            if (search.isNotBlank()) {
                val matchStyle = SpanStyle(background = colors.primary, color = colors.onPrimary)
                var start = annotatedString.text.indexOf(search, ignoreCase = true)
                while (start >= 0) {
                    addStyle(matchStyle, start, start + search.length)
                    start = annotatedString.text.indexOf(search, start + search.length, ignoreCase = true)
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth().background(background)) {
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 14.dp),
                color = colors.outlineVariant.copy(alpha = 0.5f),
                thickness = 0.5.dp,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .heightIn(min = 44.dp)
                .drawBehind {
                    if (level.priority <= LogLevel.WARNING.priority) {
                        val x = 4.dp.toPx()
                        drawLine(accent, Offset(x, 8.dp.toPx()), Offset(x, size.height - 8.dp.toPx()), 3.dp.toPx())
                    }
                }
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (isSelectionMode) {
                Icon(
                    imageVector = if (isSelected) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                    contentDescription = stringResource(if (isSelected) R.string.group_selected_title else R.string.not_selected),
                    tint = if (isSelected) colors.primary else colors.onSurfaceVariant,
                )
            }
            Text(
                text = text,
                modifier = Modifier.weight(1f),
                color = if (isSelected) colors.onPrimaryContainer else colors.onSurface,
                fontSize = 12.5.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 18.sp,
                letterSpacing = 0.sp,
            )
        }
    }
}

private val logPrefix = Regex("""^(PANIC|FATAL|ERROR|WARN(?:ING)?|INFO|DEBUG|TRACE)\b(?:\[[0-9:.+ -]+\])?""")
