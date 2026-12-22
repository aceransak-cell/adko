package com.yourapp.gifmaker.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp

@Composable
fun EditorScreen(
    viewModel: EditorViewModel,
    onPickVideo: () -> Unit,
    onPickImage: () -> Unit,
    onPickCalligraphy: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "صانع الإطارات المعدنية والمخطوطات (320×320 | 10 FPS | 256 لون)",
            style = MaterialTheme.typography.titleMedium
        )

        Spacer(modifier = Modifier.height(10.dp))

        // منطقة معاينة 320x320
        Box(
            modifier = Modifier
                .size(260.dp)
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            val bmp: Bitmap? = state.previewBitmap
            if (bmp != null && !bmp.isRecycled) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "معاينة الإطار",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
            if (state.isRendering) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = state.progressText,
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    viewModel.stopPreviewPlayback()
                    onPickVideo()
                },
                modifier = Modifier.weight(1f)
            ) { Text("فيديو") }

            OutlinedButton(
                onClick = {
                    viewModel.stopPreviewPlayback()
                    onPickImage()
                },
                modifier = Modifier.weight(1f)
            ) { Text("صورة") }

            OutlinedButton(
                onClick = {
                    viewModel.stopPreviewPlayback()
                    onPickCalligraphy()
                },
                modifier = Modifier.weight(1f)
            ) { Text("مخطوطة") }

            Button(
                onClick = viewModel::togglePreviewPlayback,
                enabled = !state.isRendering,
                modifier = Modifier.weight(1.2f)
            ) {
                Text(if (state.isPlayingPreview) "إيقاف" else "تشغيل 10FPS")
            }
        }

        if (state.isPlayingPreview || state.previewFrameIndex != 0) {
            Text(
                text = "الإطار ${state.previewFrameIndex + 1} / ${state.frameCount} • 10 FPS",
                style = MaterialTheme.typography.bodySmall
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { selectedTab = 0 },
                modifier = Modifier.weight(1f)
            ) { Text("الإطار والحركة") }

            OutlinedButton(
                onClick = { selectedTab = 1 },
                modifier = Modifier.weight(1f)
            ) { Text("الألوان والمرايا") }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            if (selectedTab == 0) {
                FrameAndMotionPanel(
                    state = state,
                    onThicknessChange = viewModel::setBezelThickness,
                    onFrameStyleChange = viewModel::setFrameStyle,
                    onFrameMotionChange = viewModel::setFrameMotionPreset,
                    onCalligraphyMotionChange = viewModel::setCalligraphyMotion,
                    onCalligraphyRotationChange = viewModel::setCalligraphyRotation,
                    onCalligraphyScaleChange = viewModel::setCalligraphyScale,
                    onCalligraphyOffsetXChange = viewModel::setCalligraphyOffsetX,
                    onCalligraphyOffsetYChange = viewModel::setCalligraphyOffsetY,
                    onNudgeCalligraphy = viewModel::nudgeCalligraphy,
                    onResetCalligraphyPosition = { viewModel.setCalligraphyOffset(0f, 0f) },
                    onCalligraphyEngravedChange = viewModel::setCalligraphyEngraved,
                    onResetDesignSettings = viewModel::resetAllDesignAndMotionSettings
                )
            } else {
                ColorShaderAndMirrorPanel(
                    state = state,
                    onMirrorModeChange = viewModel::setMirrorMode,
                    onColorCountChange = viewModel::setGradientColorCount,
                    onBaseColorChange = viewModel::setBaseColor,
                    onMetallicChange = viewModel::setMetallic,
                    onSpecularChange = viewModel::setSpecularIntensity,
                    onLiquidBandChange = viewModel::setLiquidMetalBandEnabled,
                    onChromeFinishModeChange = viewModel::setChromeFinishMode
                )
            }
        }

        state.statusMessage?.let { msg ->
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = { viewModel.setProceduralRecipeId(state.selectedProceduralRecipeId - 1) },
                enabled = !state.isRendering && state.selectedProceduralRecipeId > 0,
                modifier = Modifier.weight(1f)
            ) { Text("السابق") }
            Text(
                text = "الوصفة ${state.selectedProceduralRecipeId + 1} / 100",
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedButton(
                onClick = { viewModel.setProceduralRecipeId(state.selectedProceduralRecipeId + 1) },
                enabled = !state.isRendering && state.selectedProceduralRecipeId < 99,
                modifier = Modifier.weight(1f)
            ) { Text("التالي") }
        }

        Button(
            onClick = {
                viewModel.stopPreviewPlayback()
                viewModel.exportGif()
            },
            enabled = !state.isRendering,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("تصدير GIF (حد أقصى 2.4 MB)")
        }
    }
}
