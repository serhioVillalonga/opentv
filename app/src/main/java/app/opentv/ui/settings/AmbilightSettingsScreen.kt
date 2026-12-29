/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.opentv.core.ServiceLocator
import app.opentv.player.WledSender
import app.opentv.ui.ScreenHeader

@Composable
fun AmbilightSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { ServiceLocator.get(context).settings }
    val scope = rememberCoroutineScope()
    val testSender = remember { WledSender(settings, scope) }

    val useTextureView by settings.ambilightUseTextureView.collectAsState()
    val useVlc by settings.ambilightUseVlc.collectAsState()
    val vlcSw by settings.ambilightVlcSoftwareDecode.collectAsState()
    val wledEnabled by settings.ambilightWledEnabled.collectAsState()
    val host by settings.ambilightWledHost.collectAsState()
    val port by settings.ambilightWledPort.collectAsState()
    val protocol by settings.ambilightProtocol.collectAsState()
    val colorOrder by settings.ambilightColorOrder.collectAsState()
    val brightness by settings.ambilightBrightness.collectAsState()
    val rightLeds by settings.ambilightRightLeds.collectAsState()
    val topLeds by settings.ambilightTopLeds.collectAsState()
    val leftLeds by settings.ambilightLeftLeds.collectAsState()
    val fpsLimit by settings.ambilightFpsLimit.collectAsState()
    val smoothing by settings.ambilightSmoothing.collectAsState()
    val cropBars by settings.ambilightCropBlackBars.collectAsState()
    val debugOverlay by settings.ambilightDebugOverlay.collectAsState()

    var hostText by remember(host) { mutableStateOf(host) }
    var portText by remember(port) { mutableStateOf(port.toString()) }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 24.dp),
    ) {
        ScreenHeader("Тест амбилайта", icon = Icons.Filled.Tune) {
            HubTextButton("Назад", onBack)
        }

        Spacer(Modifier.height(16.dp))

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.widthIn(max = 760.dp),
        ) {
            item {
                AmbSwitchRow(
                    title = "TextureView вместо SurfaceView",
                    subtitle = "Нужно для Universal Ambilight и встроенного WLED",
                    checked = useTextureView,
                    onCheckedChange = settings::setAmbilightUseTextureView,
                )
            }
            item {
                AmbSwitchRow(
                    title = "Движок libVLC (задел под тест)",
                    subtitle = "Переключатель ExoPlayer ↔ libVLC (подключим зависимость позже)",
                    checked = useVlc,
                    onCheckedChange = settings::setAmbilightUseVlc,
                )
            }
            item {
                AmbSwitchRow(
                    title = "Программное декодирование VLC",
                    subtitle = "Для обхода аппаратного слоя на TCL",
                    checked = vlcSw,
                    onCheckedChange = settings::setAmbilightVlcSoftwareDecode,
                )
            }
            item {
                AmbSwitchRow(
                    title = "Встроенный отправщик в WLED",
                    subtitle = "Шлёт цвета напрямую на $host:$port (${rightLeds + topLeds + leftLeds} LED)",
                    checked = wledEnabled,
                    onCheckedChange = settings::setAmbilightWledEnabled,
                )
            }
            item {
                AmbSwitchRow(
                    title = "Обрезка чёрных полос",
                    subtitle = "Не гасить верх и низ на фильмах 21:9",
                    checked = cropBars,
                    onCheckedChange = settings::setAmbilightCropBlackBars,
                )
            }
            item {
                AmbSwitchRow(
                    title = "Мини-оверлей отладки",
                    subtitle = "Показывать Exo/VLC, Surface/Texture и FPS в углу",
                    checked = debugOverlay,
                    onCheckedChange = settings::setAmbilightDebugOverlay,
                )
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = hostText,
                        onValueChange = { hostText = it },
                        label = { Text("IP WLED") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it.filter(Char::isDigit) },
                        label = { Text("Порт") },
                        singleLine = true,
                        modifier = Modifier.width(140.dp),
                    )
                    Button(
                        onClick = {
                            settings.setAmbilightWledHost(hostText)
                            portText.toIntOrNull()?.let(settings::setAmbilightWledPort)
                        },
                        modifier = Modifier.align(Alignment.CenterVertically),
                    ) { Text("Сохранить") }
                }
            }

            item {
                AmbCycleRow(
                    title = "Протокол",
                    value = if (protocol == "DDP") "DDP" else "UDP Raw",
                    onClick = {
                        val next = if (protocol == "DDP") "UDP_RAW" else "DDP"
                        settings.setAmbilightProtocol(next)
                        settings.setAmbilightWledPort(if (next == "DDP") 4048 else 19446)
                    },
                )
            }
            item {
                AmbCycleRow(
                    title = "Порядок цветов",
                    value = colorOrder,
                    onClick = {
                        val next = when (colorOrder) {
                            "RGB" -> "GRB"
                            "GRB" -> "BRG"
                            else -> "RGB"
                        }
                        settings.setAmbilightColorOrder(next)
                    },
                )
            }

            item {
                AmbStepperRow("Яркость WLED", brightness, step = 15, min = 15, max = 255) {
                    settings.setAmbilightBrightness(it)
                }
            }
            item {
                AmbStepperRow("Диоды справа (снизу вверх)", rightLeds, step = 1, min = 0, max = 200) {
                    settings.setAmbilightRightLeds(it)
                }
            }
            item {
                AmbStepperRow("Диоды сверху (справа налево)", topLeds, step = 1, min = 0, max = 200) {
                    settings.setAmbilightTopLeds(it)
                }
            }
            item {
                AmbStepperRow("Диоды слева (сверху вниз)", leftLeds, step = 1, min = 0, max = 200) {
                    settings.setAmbilightLeftLeds(it)
                }
            }
            item {
                AmbCycleRow(
                    title = "Лимит FPS",
                    value = "$fpsLimit fps",
                    onClick = {
                        val next = when (fpsLimit) {
                            15 -> 30
                            30 -> 60
                            else -> 15
                        }
                        settings.setAmbilightFpsLimit(next)
                    },
                )
            }
            item {
                AmbCycleRow(
                    title = "Сглаживание (EMA)",
                    value = "${(smoothing * 100).toInt()}%",
                    onClick = {
                        val next = when {
                            smoothing < 0.25f -> 0.35f
                            smoothing < 0.6f -> 0.7f
                            smoothing < 0.9f -> 1.0f
                            else -> 0.15f
                        }
                        settings.setAmbilightSmoothing(next)
                    },
                )
            }

            item {
                Spacer(Modifier.height(4.dp))
                Text("Тест ленты ($host:$port)", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { testSender.sendTestColor(255, 0, 0) }) { Text("Red") }
                    Button(onClick = { testSender.sendTestColor(0, 255, 0) }) { Text("Green") }
                    Button(onClick = { testSender.sendTestColor(0, 0, 255) }) { Text("Blue") }
                    Button(onClick = { testSender.sendTestColor(0, 0, 0) }) { Text("Off") }
                }
            }
        }
    }
}

@Composable
private fun AmbSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .clip(RoundedCornerShape(14.dp))
            .background(if (focused) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
            .then(if (focused) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp)) else Modifier)
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun AmbCycleRow(title: String, value: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .clip(RoundedCornerShape(14.dp))
            .background(if (focused) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
            .then(if (focused) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp)) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun AmbStepperRow(title: String, value: Int, step: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Button(onClick = { onChange((value - step).coerceIn(min, max)) }) { Text("−") }
        Spacer(Modifier.width(12.dp))
        Text(value.toString(), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.width(12.dp))
        Button(onClick = { onChange((value + step).coerceIn(min, max)) }) { Text("+") }
    }
}
