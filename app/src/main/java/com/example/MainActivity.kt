package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.screens.EditorScreen
import com.example.ui.screens.EditorViewModel
import com.example.ui.theme.GDScriptPadTheme

class MainActivity : ComponentActivity() {

    private val viewModel: EditorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        setContent {
            GDScriptPadTheme {
                val state by viewModel.uiState.collectAsStateWithLifecycle()

                // Primary import: one-shot SAF .zip archive picker
                val zipPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument(),
                ) { uri ->
                    if (uri != null) {
                        viewModel.importFromZipUri(uri)
                    }
                }

                // Secondary import: one-shot SAF folder picker copied into app-owned projects/
                val folderPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocumentTree(),
                ) { uri ->
                    if (uri != null) {
                        viewModel.importFromSafTree(uri)
                    }
                }

                // SAF Save-as fallback for API < 29 when saving exported ZIP to Downloads
                val createZipLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("application/zip"),
                ) { uri ->
                    if (uri != null) {
                        viewModel.exportPendingProjectToUri(uri)
                    }
                }

                EditorScreen(
                    state = state,
                    onImportZip = {
                        zipPickerLauncher.launch(
                            arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"),
                        )
                    },
                    onImportFolder = { folderPickerLauncher.launch(null) },
                    onCreateExportZipDocument = { suggestedName -> createZipLauncher.launch(suggestedName) },
                    onShareIntent = { shareIntent -> startActivity(shareIntent) },
                    onLaunchPreviewIntent = { intent ->
                        startActivity(intent)
                        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
                    },
                    viewModel = viewModel,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (viewModel.uiState.value.isPreviewRunning) {
            viewModel.onReturnedFromPreview()
        }
        viewModel.refreshProjectsList()
    }
}
