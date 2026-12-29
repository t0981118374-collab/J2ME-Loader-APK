package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.ControlMode
import com.example.core.GameStatus
import com.example.core.NanoShellViewModel
import com.example.core.TapMarker
import com.example.ui.theme.MonoFontFamily

@Composable
fun J2meGameScreen(vm: NanoShellViewModel) {
    val status by vm.j2meClient.status.collectAsStateWithLifecycle()
    val title by vm.j2meClient.gameTitle.collectAsStateWithLifecycle()
    val backend by vm.j2meClient.backendLabel.collectAsStateWithLifecycle()
    val isNative by vm.j2meClient.isNativeActive.collectAsStateWithLifecycle()
    val controlMode by vm.j2meClient.controlMode.collectAsStateWithLifecycle()
    val frameBitmap by vm.j2meClient.frameBitmap.collectAsStateWithLifecycle()
    val marker by vm.j2meClient.lastMarker.collectAsStateWithLifecycle()
    val profile by vm.j2meClient.activeProfile.collectAsStateWithLifecycle()
    val texts by vm.j2meClient.lastTextSnapshot.collectAsStateWithLifecycle()

    val statusColor = when (status) {
        GameStatus.RUNNING -> MaterialTheme.colorScheme.primary
        GameStatus.PAUSED, GameStatus.STARTING, GameStatus.INSTALLING -> MaterialTheme.colorScheme.secondary
        GameStatus.ERROR -> MaterialTheme.colorScheme.error
        GameStatus.STOPPED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Control header card
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 2.dp
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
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
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(statusColor)
                            )
                            Text(
                                text = status.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = statusColor
                            )
                            Text(
                                text = "• $backend",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isNative) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilledTonalIconButton(
                            onClick = {
                                if (status == GameStatus.RUNNING) vm.j2meClient.pause(true)
                                else if (status == GameStatus.PAUSED) vm.j2meClient.pause(false)
                                else vm.openJarInGameScreen("@internal/workspace/hello.jar")
                            },
                            modifier = Modifier.testTag("game_play_pause_button")
                        ) {
                            Icon(
                                imageVector = if (status == GameStatus.RUNNING) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (status == GameStatus.RUNNING) "Tạm dừng" else "Chạy game"
                            )
                        }
                        FilledTonalIconButton(
                            onClick = { vm.j2meClient.restart() },
                            modifier = Modifier.testTag("game_restart_button")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Chạy lại")
                        }
                        FilledTonalIconButton(
                            onClick = { vm.j2meClient.stop() },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer
                            ),
                            modifier = Modifier.testTag("game_stop_button")
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = "Dừng game")
                        }
                    }
                }

                // Dual Control 3-mode bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ControlMode.entries.forEach { mode ->
                        val selected = controlMode == mode
                        FilterChip(
                            selected = selected,
                            onClick = { vm.j2meClient.setControlMode(mode) },
                            label = {
                                Text(
                                    text = mode.shortLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1
                                )
                            },
                            leadingIcon = if (selected) {
                                {
                                    Icon(
                                        imageVector = when (mode) {
                                            ControlMode.DUAL -> Icons.Default.SwapHoriz
                                            ControlMode.USER_ONLY -> Icons.Default.SportsEsports
                                            ControlMode.AI_ONLY -> Icons.Default.AutoAwesome
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else null,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("control_mode_${mode.name.lowercase()}")
                        )
                    }
                }
            }
        }

        // Game Viewport Canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 360.dp)
                .aspectRatio(240f / 320f)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF070A10))
                .border(
                    width = 1.5.dp,
                    color = if (controlMode == ControlMode.AI_ONLY) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.outline
                    },
                    shape = RoundedCornerShape(18.dp)
                )
                .pointerInput(controlMode, status) {
                    detectTapGestures { offset ->
                        if (status == GameStatus.RUNNING && controlMode != ControlMode.AI_ONLY) {
                            val gx = (offset.x / size.width * vm.j2meClient.frameWidth).toInt()
                            val gy = (offset.y / size.height * vm.j2meClient.frameHeight).toInt()
                            vm.j2meClient.sendTap(gx, gy, fromAi = false)
                        }
                    }
                }
                .testTag("game_viewport_canvas"),
            contentAlignment = Alignment.Center
        ) {
            val bmp = frameBitmap
            if (bmp != null && status != GameStatus.STOPPED) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Màn hình game J2ME",
                    contentScale = ContentScale.Fit,
                    filterQuality = FilterQuality.None,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(24.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.SportsEsports,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(44.dp)
                    )
                    Text(
                        text = "Sẵn sàng chạy J2ME",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Nạp tệp .jar từ tab Dự án hoặc nhấn nút dưới để chạy thử hello.jar.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = { vm.openJarInGameScreen("@internal/workspace/hello.jar") },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("game_start_hello_button")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Chạy hello.jar")
                    }
                }
            }

            // AI action marker overlay
            val activeMarker = marker
            if (activeMarker != null) {
                GameMarkerOverlay(marker = activeMarker, modifier = Modifier.fillMaxSize())
            }

            // Read-only AI mode badge
            androidx.compose.animation.AnimatedVisibility(
                visible = controlMode == ControlMode.AI_ONLY && status == GameStatus.RUNNING,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.92f)
                ) {
                    Text(
                        text = "Chỉ xem (AI chơi)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }

        // Captured text hook summary chip
        if (texts.isNotEmpty() && status == GameStatus.RUNNING) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "TEXT(${texts.size}):",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = texts.take(3).joinToString(" | ") { it.text },
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Dynamic Macro Bar from GameProfile JSON
        val macros = profile?.macros.orEmpty()
        if (macros.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Macro Bar (${profile?.gameId ?: "profile"}.json)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp)
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp)
                ) {
                    items(macros) { m ->
                        Surface(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { vm.j2meClient.runMacro(m) }
                                .testTag("macro_${m.label.lowercase().replace(" ", "_")}"),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Default.Bolt,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = m.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                }
            }
        }

        // D-pad & Softkeys (visible in DUAL and USER_ONLY modes)
        AnimatedVisibility(visible = controlMode != ControlMode.AI_ONLY) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 420.dp),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        PadTextButton("LSK", Modifier.testTag("key_lsk")) { vm.j2meClient.sendKey("LSK", false) }
                        PadIconButton(Icons.Default.KeyboardArrowUp, "Lên", Modifier.testTag("key_up")) {
                            vm.j2meClient.sendKey("UP", false)
                        }
                        PadTextButton("RSK", Modifier.testTag("key_rsk")) { vm.j2meClient.sendKey("RSK", false) }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        PadIconButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Trái", Modifier.testTag("key_left")) {
                            vm.j2meClient.sendKey("LEFT", false)
                        }
                        Button(
                            onClick = { vm.j2meClient.sendKey("FIRE", false) },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier
                                .heightIn(min = 52.dp)
                                .widthIn(min = 96.dp)
                                .testTag("key_ok")
                        ) {
                            Text("OK / FIRE", style = MaterialTheme.typography.labelLarge)
                        }
                        PadIconButton(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Phải", Modifier.testTag("key_right")) {
                            vm.j2meClient.sendKey("RIGHT", false)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        PadTextButton("NUM1", Modifier.testTag("key_num1")) { vm.j2meClient.sendKey("NUM1", false) }
                        PadIconButton(Icons.Default.KeyboardArrowDown, "Xuống", Modifier.testTag("key_down")) {
                            vm.j2meClient.sendKey("DOWN", false)
                        }
                        PadTextButton("TEXT", Modifier.testTag("key_quick_text")) { vm.runDiagTest2GetText() }
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun PadTextButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .widthIn(min = 76.dp)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(12.dp)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 12.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFontFamily, fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun PadIconButton(icon: ImageVector, desc: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .widthIn(min = 76.dp)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(12.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = desc, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
        }
    }
}

@Composable
private fun GameMarkerOverlay(marker: TapMarker, modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.secondary
    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val sx = marker.xFraction * size.width
            val sy = marker.yFraction * size.height
            if (marker.isSwipe) {
                val ex = marker.endXFraction * size.width
                val ey = marker.endYFraction * size.height
                drawLine(accent, Offset(sx, sy), Offset(ex, ey), strokeWidth = 6f)
                drawCircle(accent, radius = 14f, center = Offset(ex, ey))
            } else {
                drawCircle(accent.copy(alpha = 0.25f), radius = 34f, center = Offset(sx, sy))
                drawCircle(accent, radius = 22f, center = Offset(sx, sy), style = Stroke(width = 4f))
                drawCircle(accent, radius = 6f, center = Offset(sx, sy))
            }
        }
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp),
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.92f)
        ) {
            Text(
                text = "AI: ${marker.targetLabel}",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                color = MaterialTheme.colorScheme.onSecondary,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}
