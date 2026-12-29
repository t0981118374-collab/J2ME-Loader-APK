package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.NanoShellViewModel
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.SwatchAmber
import com.example.ui.theme.SwatchBlue
import com.example.ui.theme.SwatchMint
import com.example.ui.theme.SwatchRed

@Composable
fun PlaygroundScreen(vm: NanoShellViewModel) {
    val state by vm.playground.collectAsStateWithLifecycle()

    val boxColor by animateColorAsState(
        targetValue = when (state.selectedColor) {
            "red" -> SwatchRed
            "blue" -> SwatchBlue
            "amber" -> SwatchAmber
            else -> SwatchMint
        },
        label = "color_box_anim"
    )

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Color box card
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .testTag("color_box"),
                shape = RoundedCornerShape(20.dp),
                color = boxColor.copy(alpha = 0.16f)
            ) {
                Row(
                    modifier = Modifier
                        .border(1.5.dp, boxColor, RoundedCornerShape(20.dp))
                        .padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(boxColor),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Palette,
                            contentDescription = "Màu trạng thái",
                            tint = Color(0xFF0B0E14),
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Vùng thử Cầu nối (${state.selectedColor.uppercase()})",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = state.statusText,
                            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // 4 Color buttons
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Chọn màu (`set_color`)", style = MaterialTheme.typography.titleSmall)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ColorBtn("Mint", SwatchMint, state.selectedColor == "mint", Modifier.weight(1f).testTag("btn_green")) {
                            vm.setPlaygroundColor("mint")
                        }
                        ColorBtn("Red", SwatchRed, state.selectedColor == "red", Modifier.weight(1f).testTag("btn_red")) {
                            vm.setPlaygroundColor("red")
                        }
                        ColorBtn("Blue", SwatchBlue, state.selectedColor == "blue", Modifier.weight(1f).testTag("btn_blue")) {
                            vm.setPlaygroundColor("blue")
                        }
                        ColorBtn("Amber", SwatchAmber, state.selectedColor == "amber", Modifier.weight(1f).testTag("btn_amber")) {
                            vm.setPlaygroundColor("amber")
                        }
                    }
                }
            }

            // 3 Switches
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Công tắc (`toggle`)", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(6.dp))
                    ToggleRow("Power", "switch_power", state.powerOn) { vm.setPlaygroundToggle("power", it) }
                    ToggleRow("Turbo", "switch_turbo", state.turboOn) { vm.setPlaygroundToggle("turbo", it) }
                    ToggleRow("Alert", "switch_alert", state.alertOn) { vm.setPlaygroundToggle("alert", it) }
                }
            }

            // Slider
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Cường độ (`set_level`)", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "${(state.level * 100).toInt()}%",
                            style = MaterialTheme.typography.labelLarge.copy(fontFamily = MonoFontFamily),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = state.level,
                        onValueChange = { vm.setPlaygroundLevel(it) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("slider_level")
                    )
                }
            }
        }

        // AI TapMarker crosshair overlay
        state.lastMarker?.let { m ->
            val accent = MaterialTheme.colorScheme.secondary
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = m.xFraction * size.width
                val cy = m.yFraction * size.height
                drawCircle(accent.copy(alpha = 0.2f), radius = 48f, center = Offset(cx, cy))
                drawCircle(accent, radius = 30f, center = Offset(cx, cy), style = Stroke(width = 4f))
                drawLine(accent, Offset(cx - 42f, cy), Offset(cx + 42f, cy), strokeWidth = 3f)
                drawLine(accent, Offset(cx, cy - 42f), Offset(cx, cy + 42f), strokeWidth = 3f)
            }
        }

        // Touch-blocking AI Lock overlay
        if (state.isLockedByAi) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.78f))
                    .pointerInput(Unit) { detectTapGestures { } }
                    .testTag("playground_lock_overlay"),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.errorContainer
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Default.Lock,
                            contentDescription = "AI đang khóa",
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = state.lockReason,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Button(
                            onClick = { vm.emergencyUnlockPlayground() },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("playground_unlock_button")
                        ) {
                            Text("Mở khóa khẩn cấp")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColorBtn(
    label: String,
    color: Color,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.onSurface else color.copy(alpha = 0.4f),
                shape = RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = color.copy(alpha = if (selected) 0.35f else 0.16f)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 10.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun ToggleRow(
    label: String,
    tag: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(tag, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag)
        )
    }
}
