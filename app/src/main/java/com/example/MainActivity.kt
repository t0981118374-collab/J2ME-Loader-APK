package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.MainTab
import com.example.core.NanoShellViewModel
import com.example.core.ScreenMode
import com.example.ui.screens.AiBrowserScreen
import com.example.ui.screens.HtmlSandboxScreen
import com.example.ui.screens.J2meGameScreen
import com.example.ui.screens.PlaygroundScreen
import com.example.ui.screens.SettingsLogsScreen
import com.example.ui.screens.TerminalScreen
import com.example.ui.screens.WorkspaceExplorerScreen
import com.example.ui.theme.NanoShellTheme

class MainActivity : ComponentActivity() {
    private val vm: NanoShellViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val darkTheme by vm.darkTheme.collectAsStateWithLifecycle()
            NanoShellTheme(darkTheme = darkTheme) {
                NanoShellRoot(vm = vm)
            }
        }
    }
}

@Composable
private fun NanoShellRoot(vm: NanoShellViewModel) {
    val activeTab by vm.activeTab.collectAsStateWithLifecycle()
    val screenMode by vm.screenMode.collectAsStateWithLifecycle()
    val darkTheme by vm.darkTheme.collectAsStateWithLifecycle()
    val notice by vm.noticeBanner.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val playground by vm.playground.collectAsStateWithLifecycle()
    val gameStatus by vm.j2meClient.status.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        vm.toastEvent.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    // Back handler returns to main Screen tab from secondary tabs
    BackHandler(enabled = activeTab != MainTab.SCREEN) {
        vm.switchTab(MainTab.SCREEN)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                Column(modifier = Modifier.statusBarsPadding()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when (activeTab) {
                                    MainTab.SCREEN -> "NanoShell • ${screenMode.label}"
                                    else -> "NanoShell • ${activeTab.label}"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary)
                                )
                                Text(
                                    text = "Game: ${gameStatus.label} • Bridge sẵn sàng",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (playground.isLockedByAi) {
                                Button(
                                    onClick = { vm.emergencyUnlockPlayground() },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                        contentColor = MaterialTheme.colorScheme.onError
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("emergency_unlock_topbar_button")
                                ) {
                                    Icon(Icons.Default.LockOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Mở khóa", maxLines = 1)
                                }
                            }
                            IconButton(
                                onClick = { vm.toggleTheme() },
                                modifier = Modifier.testTag("theme_toggle_button")
                            ) {
                                Icon(
                                    imageVector = if (darkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                                    contentDescription = "Đổi giao diện sáng/tối"
                                )
                            }
                        }
                    }

                    // Cross-tab AI action NoticeBanner
                    AnimatedVisibility(visible = notice != null) {
                        notice?.let { banner ->
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { vm.dismissNoticeAndOpen() }
                                    .testTag("notice_banner")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${banner.message} · Xem",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    IconButton(onClick = { vm.dismissNotice() }) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = "Đóng thông báo",
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Progress Banner
                    AnimatedVisibility(visible = progress.visible) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = progress.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.height(3.dp))
                            val frac = progress.fraction
                            if (frac != null) {
                                LinearProgressIndicator(
                                    progress = { frac },
                                    modifier = Modifier.fillMaxWidth().height(3.dp)
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(3.dp))
                            }
                        }
                    }
                }
            }
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)
            ) {
                MainTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    val icon = when (tab) {
                        MainTab.SCREEN -> if (selected) Icons.Filled.SportsEsports else Icons.Outlined.SportsEsports
                        MainTab.AI -> if (selected) Icons.Filled.Public else Icons.Outlined.Public
                        MainTab.PROJECT -> if (selected) Icons.Filled.Folder else Icons.Outlined.Folder
                        MainTab.SETTINGS -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
                    }
                    NavigationBarItem(
                        selected = selected,
                        onClick = { vm.switchTab(tab) },
                        icon = { Icon(icon, contentDescription = tab.label) },
                        label = { Text(tab.label, maxLines = 1) },
                        modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}")
                    )
                }
            }
        }
    ) { innerPadding ->
        // Preserved-state ContentHost: AI WebView pool stays mounted & alive in background;
        // other tabs read from durable ViewModel StateFlows and render cleanly with zero touch leak.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Tab 2: AI WebView Browser (always mounted so Perchance / AI tabs never reload!)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(if (activeTab == MainTab.AI) 2f else 0f)
                    .alpha(if (activeTab == MainTab.AI) 1f else 0f)
            ) {
                AiBrowserScreen(vm = vm, isTabVisible = activeTab == MainTab.AI)
            }

            // Tab 1: Màn hình (Game J2ME | Terminal | Vùng thử | HTML)
            if (activeTab == MainTab.SCREEN) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .zIndex(2f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ScreenMode.entries.forEach { mode ->
                            FilterChip(
                                selected = screenMode == mode,
                                onClick = { vm.switchScreenMode(mode) },
                                label = { Text(mode.label, maxLines = 1, style = MaterialTheme.typography.labelMedium) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("screen_mode_${mode.name.lowercase()}")
                            )
                        }
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        when (screenMode) {
                            ScreenMode.J2ME -> J2meGameScreen(vm)
                            ScreenMode.TERMINAL -> TerminalScreen(vm)
                            ScreenMode.PLAYGROUND -> PlaygroundScreen(vm)
                            ScreenMode.HTML -> HtmlSandboxScreen(vm)
                        }
                    }
                }
            }

            // Tab 3: Dual-zone Explorer
            if (activeTab == MainTab.PROJECT) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .zIndex(2f)
                ) {
                    WorkspaceExplorerScreen(vm)
                }
            }

            // Tab 4: Settings & Logs
            if (activeTab == MainTab.SETTINGS) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .zIndex(2f)
                ) {
                    SettingsLogsScreen(vm)
                }
            }
        }
    }
}
