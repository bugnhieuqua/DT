package com.example.ui.studio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SystemUpdateAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.R
import com.example.core.EngineStatus
import com.example.ui.theme.LocalNhacSemanticColors

@Composable
fun StudioShell(
    activeTabId: String,
    isDarkTheme: Boolean,
    engineStatus: EngineStatus,
    downloadRunningPercent: Int?,
    videoRunningPercent: Int?,
    snackbarMessage: String?,
    onSelectTab: (String, String?) -> Unit,
    onToggleTheme: () -> Unit,
    onUpdateYtDlp: () -> Unit,
    onShowMessage: (String) -> Unit,
    onConsumeSnackbar: () -> Unit,
    isFloatingPanel: Boolean = false,
    miniPlayer: (@Composable () -> Unit)? = null,
    content: @Composable (activeHubId: String) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val snackbarHostState = remember { SnackbarHostState() }
    var showQuickSearch by remember { mutableStateOf(false) }

    LaunchedEffect(snackbarMessage) {
        if (!snackbarMessage.isNullOrBlank()) {
            snackbarHostState.showSnackbar(snackbarMessage)
            onConsumeSnackbar()
        }
    }

    val resolvedHubId = ToolRegistry.resolveHubId(activeTabId)

    BackHandler(enabled = resolvedHubId != ToolRegistry.TAB_DOWNLOAD) {
        onSelectTab(ToolRegistry.TAB_DOWNLOAD, null)
    }

    val navTabs = remember(downloadRunningPercent, videoRunningPercent) {
        ToolRegistry.primaryHubs.map { hub ->
            val pct = when (hub.id) {
                ToolRegistry.TAB_DOWNLOAD -> downloadRunningPercent
                ToolRegistry.TAB_VIDEO -> videoRunningPercent
                else -> null
            }
            NavTabItem(id = hub.id, label = hub.shortTitle, icon = hub.icon, runningPercent = pct)
        }
    }

    val currentTitle = remember(resolvedHubId) {
        ToolRegistry.findHub(resolvedHubId).title
    }

    if (showQuickSearch) {
        QuickSearchDialog(
            onDismiss = { showQuickSearch = false },
            onSelectTool = { tool ->
                showQuickSearch = false
                if (tool.status == ToolStatus.READY) {
                    onSelectTab(tool.parentHubId, tool.modeHint)
                } else {
                    onShowMessage("${tool.title} - Sắp có")
                }
            }
        )
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(colorScheme.background)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.key == Key.K) {
                    showQuickSearch = true
                    true
                } else {
                    false
                }
            }
    ) {
        val isLargeScreen = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                StudioGradientTopHeader(
                    currentTitle = currentTitle,
                    isLargeScreen = isLargeScreen,
                    tabs = navTabs,
                    activeTabId = resolvedHubId,
                    isDarkTheme = isDarkTheme,
                    showYtDlpUpdate = resolvedHubId == ToolRegistry.TAB_DOWNLOAD,
                    engineStatus = engineStatus,
                    onSelectTab = { id -> onSelectTab(id, null) },
                    onOpenSearch = { showQuickSearch = true },
                    onToggleTheme = onToggleTheme,
                    onUpdateYtDlp = onUpdateYtDlp,
                    isFloatingPanel = isFloatingPanel
                )
            },
            bottomBar = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    miniPlayer?.invoke()
                    if (!isLargeScreen) {
                        StudioBottomNavBar(
                            tabs = navTabs,
                            activeTabId = resolvedHubId,
                            onSelectTab = { id -> onSelectTab(id, null) },
                            applyNavigationBarPadding = !isFloatingPanel
                        )
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                content(resolvedHubId)
            }
        }
    }
}

/**
 * Full-bleed edge-to-edge Zalo-style Linear Gradient Header.
 * Standalone transparent 3D DT logo floats directly on the gradient (no box, no clip, no border).
 */
@Composable
private fun StudioGradientTopHeader(
    currentTitle: String,
    isLargeScreen: Boolean,
    tabs: List<NavTabItem>,
    activeTabId: String,
    isDarkTheme: Boolean,
    showYtDlpUpdate: Boolean,
    engineStatus: EngineStatus,
    onSelectTab: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onToggleTheme: () -> Unit,
    onUpdateYtDlp: () -> Unit,
    isFloatingPanel: Boolean = false
) {
    val semantics = LocalNhacSemanticColors.current
    val isBusy = engineStatus is EngineStatus.Initializing || engineStatus is EngineStatus.Updating

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(semantics.headerGradient)
            .then(if (isFloatingPanel) Modifier else Modifier.statusBarsPadding())
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f, fill = false)
            ) {
                // Standalone 3D transparent DT mark (zero box, zero clip, zero border)
                Image(
                    painter = painterResource(R.drawable.ic_dtstudio_logo_3d),
                    contentDescription = stringResource(R.string.app_name),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(width = 44.dp, height = 32.dp)
                )
                Text(
                    text = currentTitle,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isLargeScreen) {
                StudioInlineTopNav(
                    tabs = tabs,
                    activeTabId = activeTabId,
                    onSelectTab = onSelectTab,
                    modifier = Modifier.padding(horizontal = 10.dp)
                )
            }

            // Compact trio of crisp white icon actions
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                if (showYtDlpUpdate) {
                    IconButton(
                        onClick = onUpdateYtDlp,
                        enabled = !isBusy,
                        modifier = Modifier.size(40.dp).testTag("update_ytdlp_button")
                    ) {
                        if (engineStatus is EngineStatus.Updating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.SystemUpdateAlt,
                                contentDescription = stringResource(R.string.update_ytdlp),
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onOpenSearch,
                    modifier = Modifier.size(40.dp).testTag("quick_search_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = "Tìm kiếm",
                        tint = Color.White,
                        modifier = Modifier.size(21.dp)
                    )
                }

                IconButton(
                    onClick = onToggleTheme,
                    modifier = Modifier.size(40.dp).testTag("theme_toggle_button")
                ) {
                    Icon(
                        imageVector = if (isDarkTheme) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                        contentDescription = if (isDarkTheme) {
                            stringResource(R.string.theme_toggle_light)
                        } else {
                            stringResource(R.string.theme_toggle_dark)
                        },
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickSearchDialog(
    onDismiss: () -> Unit,
    onSelectTool: (StudioTool) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    val results = remember(query) { ToolRegistry.searchTools(query, includeComingSoon = true) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = colorScheme.surface,
            border = BorderStroke(1.dp, colorScheme.outline)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("quick_search_input"),
                    singleLine = true,
                    placeholder = { Text("Tìm kiếm", maxLines = 1) },
                    leadingIcon = {
                        Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    trailingIcon = {
                        IconButton(onClick = { if (query.isNotEmpty()) query = "" else onDismiss() }) {
                            Icon(Icons.Outlined.Close, contentDescription = "Đóng", modifier = Modifier.size(18.dp))
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colorScheme.primary,
                        unfocusedBorderColor = colorScheme.outline
                    )
                )

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(results, key = { it.id }) { tool ->
                        val isReady = tool.status == ToolStatus.READY
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onSelectTool(tool) }
                                .padding(horizontal = 10.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = tool.icon,
                                contentDescription = null,
                                tint = if (isReady) colorScheme.primary else colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = tool.title,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (isReady) colorScheme.onBackground else colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            if (!isReady) {
                                Text(
                                    text = "Sắp có",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
