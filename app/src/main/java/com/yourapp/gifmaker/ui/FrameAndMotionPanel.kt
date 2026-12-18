package com.yourapp.gifmaker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yourapp.gifmaker.model.CalligraphyMotionPreset
import com.yourapp.gifmaker.model.FrameMotionPreset
import com.yourapp.gifmaker.model.FrameStyle
import com.yourapp.gifmaker.model.RenderConfig

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FrameAndMotionPanel(
    state: EditorUiState,
    onThicknessChange: (Float) -> Unit,
    onFrameStyleChange: (FrameStyle) -> Unit,
    onFrameMotionChange: (FrameMotionPreset) -> Unit,
    onCalligraphyMotionChange: (CalligraphyMotionPreset) -> Unit,
    onCalligraphyRotationChange: (Float) -> Unit,
    onCalligraphyScaleChange: (Float) -> Unit,
    onCalligraphyOffsetXChange: (Float) -> Unit,
    onCalligraphyOffsetYChange: (Float) -> Unit,
    onNudgeCalligraphy: (Float, Float) -> Unit,
    onResetCalligraphyPosition: () -> Unit,
    onCalligraphyEngravedChange: (Boolean) -> Unit,
    onResetDesignSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val maxOffset = RenderConfig.OUTER_RADIUS * 0.65f
    val stepPx = 6f

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "سماكة الإطار للداخل (نصف القطر الخارجي 160 ثابت): ${"%.1f".format(state.bezelThicknessPx)} px",
            style = MaterialTheme.typography.bodyMedium
        )
        Slider(
            value = state.bezelThicknessPx,
            onValueChange = onThicknessChange,
            valueRange = RenderConfig.MIN_BEZEL_THICKNESS..RenderConfig.MAX_BEZEL_THICKNESS
        )

        Text(text = "شكل الإطار المعدني", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FrameStyle.entries.forEach { style ->
                FilterChip(
                    selected = state.frameStyle == style,
                    onClick = { onFrameStyleChange(style) },
                    label = { Text(style.titleAr) }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("حفر داخلي للمخطوطة (Inner Emboss)", style = MaterialTheme.typography.bodyMedium)
            Switch(checked = state.calligraphyEngraved, onCheckedChange = onCalligraphyEngravedChange)
        }
        OutlinedButton(onClick = onResetDesignSettings, enabled = !state.isRendering, modifier = Modifier.fillMaxWidth()) {
            Text("إعادة ضبط إعدادات التصميم والحركة")
        }

        Text(text = "حركة الإطار", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FrameMotionPreset.entries.forEach { preset ->
                FilterChip(
                    selected = state.frameMotionPreset == preset,
                    onClick = { onFrameMotionChange(preset) },
                    label = { Text(preset.titleAr) }
                )
            }
        }

        Text(text = "حركة المخطوطة", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CalligraphyMotionPreset.entries.forEach { preset ->
                FilterChip(
                    selected = state.calligraphyMotionPreset == preset,
                    onClick = { onCalligraphyMotionChange(preset) },
                    label = { Text(preset.titleAr) }
                )
            }
        }

        Text(
            text = "موقع المخطوطة: أفقي ${state.calligraphyOffsetX.toInt()} px | رأسي ${state.calligraphyOffsetY.toInt()} px",
            style = MaterialTheme.typography.bodySmall
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedButton(onClick = { onNudgeCalligraphy(-stepPx, 0f) }, modifier = Modifier.weight(1f)) {
                Text("يسار")
            }
            OutlinedButton(onClick = { onNudgeCalligraphy(stepPx, 0f) }, modifier = Modifier.weight(1f)) {
                Text("يمين")
            }
            OutlinedButton(onClick = { onNudgeCalligraphy(0f, -stepPx) }, modifier = Modifier.weight(1f)) {
                Text("أعلى")
            }
            OutlinedButton(onClick = { onNudgeCalligraphy(0f, stepPx) }, modifier = Modifier.weight(1f)) {
                Text("أسفل")
            }
        }
        OutlinedButton(
            onClick = onResetCalligraphyPosition,
            modifier = Modifier.fillMaxWidth()
        ) { Text("إعادة التوسيط") }

        Text(
            text = "الإزاحة الأفقية (يسار / يمين): ${state.calligraphyOffsetX.toInt()} px",
            style = MaterialTheme.typography.bodySmall
        )
        Slider(
            value = state.calligraphyOffsetX.coerceIn(-maxOffset, maxOffset),
            onValueChange = onCalligraphyOffsetXChange,
            valueRange = -maxOffset..maxOffset
        )
        Text(
            text = "الإزاحة الرأسية (أعلى / أسفل): ${state.calligraphyOffsetY.toInt()} px",
            style = MaterialTheme.typography.bodySmall
        )
        Slider(
            value = state.calligraphyOffsetY.coerceIn(-maxOffset, maxOffset),
            onValueChange = onCalligraphyOffsetYChange,
            valueRange = -maxOffset..maxOffset
        )

        Text(
            text = "زاوية دوران المخطوطة: ${state.calligraphyRotationDeg.toInt()}°",
            style = MaterialTheme.typography.bodySmall
        )
        Slider(
            value = state.calligraphyRotationDeg,
            onValueChange = onCalligraphyRotationChange,
            valueRange = 0f..360f
        )
        Text(
            text = "حجم المخطوطة: ${"%.2f".format(state.calligraphyScale)}x",
            style = MaterialTheme.typography.bodySmall
        )
        Slider(
            value = state.calligraphyScale,
            onValueChange = onCalligraphyScaleChange,
            valueRange = 0.4f..1.6f
        )
    }
}
