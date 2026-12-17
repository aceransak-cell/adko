package com.yourapp.gifmaker.ui

import android.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.yourapp.gifmaker.model.ChromeFinishMode
import com.yourapp.gifmaker.model.MirrorMode

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorShaderAndMirrorPanel(
    state: EditorUiState,
    onMirrorModeChange: (MirrorMode) -> Unit,
    onColorCountChange: (Int) -> Unit,
    onBaseColorChange: (Int) -> Unit,
    onMetallicChange: (Float) -> Unit,
    onSpecularChange: (Float) -> Unit,
    onLiquidBandChange: (Boolean) -> Unit,
    onChromeFinishModeChange: (ChromeFinishMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val hsv = remember(state.baseColorArgb) {
        FloatArray(3).also { Color.colorToHSV(state.baseColorArgb, it) }
    }
    val hue = hsv[0]
    val saturation = hsv[1]
    val value = hsv[2]

    val quickColors = listOf(
        "أزرق" to Color.rgb(0, 145, 255),
        "ذهبي" to Color.rgb(235, 185, 65),
        "فضي/كروم" to Color.rgb(205, 215, 225),
        "أحمر" to Color.rgb(230, 55, 75),
        "أخضر" to Color.rgb(35, 195, 130),
        "بنفسجي" to Color.rgb(155, 80, 245)
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(text = "القص الدائري والمرايا", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MirrorMode.entries.forEach { mode ->
                FilterChip(
                    selected = state.mirrorMode == mode,
                    onClick = { onMirrorModeChange(mode) },
                    label = { Text(mode.titleAr) }
                )
            }
        }

        Text(text = "طابع الكروم واللمعان", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ChromeFinishMode.entries.forEach { mode ->
                FilterChip(
                    selected = state.chromeFinishMode == mode,
                    onClick = { onChromeFinishModeChange(mode) },
                    label = { Text(mode.titleAr) }
                )
            }
        }

        Text(text = "توزيع التدرج الذكي", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(7, 8).forEach { count ->
                FilterChip(
                    selected = state.gradientColorCount == count,
                    onClick = { onColorCountChange(count) },
                    label = { Text("$count ألوان") }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = "طيف الألوان الكامل (أي لون)", style = MaterialTheme.typography.titleSmall)
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(androidx.compose.ui.graphics.Color(state.baseColorArgb))
                    .border(
                        1.dp,
                        MaterialTheme.colorScheme.outline,
                        CircleShape
                    )
            )
        }

        Text(
            text = "درجة اللون (Hue): ${hue.toInt()}°",
            style = MaterialTheme.typography.bodySmall
        )
        Slider(
            value = hue,
            onValueChange = { newHue ->
                onBaseColorChange(
                    Color.HSVToColor(
                        floatArrayOf(
                            newHue.coerceIn(0f, 360f),
                            saturation.coerceAtLeast(0.25f),
                            value.coerceAtLeast(0.25f)
                        )
                    )
                )
            },
            valueRange = 0f..360f
        )

        Text(
            text = "التشبع اللوني (Saturation): ${(saturation * 100).toInt()}%",
            style = MaterialTheme.typography.bodySmall
        )
        Slider(
            value = saturation,
            onValueChange = { newSat ->
                onBaseColorChange(
                    Color.HSVToColor(floatArrayOf(hue, newSat, value))
                )
            },
            valueRange = 0f..1f
        )

        Text(
            text = "الإضاءة/السطوع (Value): ${(value * 100).toInt()}%",
            style = MaterialTheme.typography.bodySmall
        )
        Slider(
            value = value,
            onValueChange = { newVal ->
                onBaseColorChange(
                    Color.HSVToColor(floatArrayOf(hue, saturation, newVal))
                )
            },
            valueRange = 0f..1f
        )

        Text(text = "اختصارات سريعة", style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            quickColors.forEach { (label, argb) ->
                FilterChip(
                    selected = state.baseColorArgb == argb,
                    onClick = { onBaseColorChange(argb) },
                    label = { Text(label) }
                )
            }
        }

        Text(
            text = "المعدنية وانعكاس الكروم: ${(state.metallic * 100).toInt()}%",
            style = MaterialTheme.typography.bodySmall
        )
        Slider(value = state.metallic, onValueChange = onMetallicChange)

        Text(
            text = "شدة اللمعان (Specular): ${(state.specularIntensity * 100).toInt()}%",
            style = MaterialTheme.typography.bodySmall
        )
        Slider(value = state.specularIntensity, onValueChange = onSpecularChange)

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = "انعكاس السائل المعدني", style = MaterialTheme.typography.bodyMedium)
            Switch(
                checked = state.enableLiquidMetalBand,
                onCheckedChange = onLiquidBandChange
            )
        }
    }
}
