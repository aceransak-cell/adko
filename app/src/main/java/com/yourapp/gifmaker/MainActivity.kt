package com.yourapp.gifmaker

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import com.yourapp.gifmaker.ui.EditorScreen
import com.yourapp.gifmaker.ui.EditorViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: EditorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            val videoPicker = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.GetContent()
            ) { uri ->
                if (uri != null) viewModel.onMediaPicked(uri, isVideo = true)
            }

            val imagePicker = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.GetContent()
            ) { uri ->
                if (uri != null) viewModel.onMediaPicked(uri, isVideo = false)
            }

            val calligraphyPicker = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.GetContent()
            ) { uri ->
                if (uri != null) viewModel.onCalligraphyPicked(uri)
            }

            MaterialTheme {
                Surface {
                    EditorScreen(
                        viewModel = viewModel,
                        onPickVideo = { videoPicker.launch("video/*") },
                        onPickImage = { imagePicker.launch("image/*") },
                        onPickCalligraphy = { calligraphyPicker.launch("image/*") }
                    )
                }
            }
        }
    }
}
