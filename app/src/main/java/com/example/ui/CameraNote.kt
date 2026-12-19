package com.example.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.lifecycle.viewModelScope
import com.example.capture.CaptureShortVideo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/** The three ways to start a note from the camera bar button. */
class CameraNoteActions(
    val takePhoto: () -> Unit,
    val recordVideo: () -> Unit,
    val pickImages: () -> Unit,
)

/**
 * "New note with camera": a photo or a short video from the phone camera (or images from the
 * photo picker) becomes a new note, which then opens. The web app offers the same with the webcam.
 */
@Composable
fun rememberCameraNoteActions(viewModel: MyKeepViewModel, onOpenNote: (String) -> Unit): CameraNoteActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // The file the camera is writing into; kept across the activity being recreated meanwhile.
    var pendingPath by rememberSaveable { mutableStateOf<String?>(null) }

    fun open(id: String?) {
        if (id != null) scope.launch(Dispatchers.Main.immediate) { onOpenNote(id) }
    }

    val photoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val file = pendingPath?.let(::File) ?: return@rememberLauncherForActivityResult
        pendingPath = null
        scope.launch { open(viewModel.newNoteFromCameraPhoto(file, saved)) }
    }
    val videoLauncher = rememberLauncherForActivityResult(CaptureShortVideo()) { _ ->
        // Some camera apps report failure even after saving, so the file itself decides.
        val file = pendingPath?.let(::File) ?: return@rememberLauncherForActivityResult
        pendingPath = null
        // Compressing can take a while; the view model keeps it going if the screen is rebuilt.
        viewModel.viewModelScope.launch(Dispatchers.Default) { open(viewModel.attachCameraVideo(null, file)) }
    }
    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) scope.launch { open(viewModel.newNoteFromImages(uris)) }
    }

    fun uriFor(file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    return CameraNoteActions(
        takePhoto = {
            val file = viewModel.newCameraPhotoFile()
            pendingPath = file.absolutePath
            runCatching { photoLauncher.launch(uriFor(file)) }.onFailure {
                pendingPath = null
                viewModel.emitMessage("No camera app found")
            }
        },
        recordVideo = {
            val file = viewModel.newCameraVideoFile()
            pendingPath = file.absolutePath
            runCatching { videoLauncher.launch(uriFor(file)) }.onFailure {
                pendingPath = null
                viewModel.emitMessage("No camera app found")
            }
        },
        pickImages = {
            runCatching {
                pickLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }.onFailure { viewModel.emitMessage("No photo picker found on this device.") }
        },
    )
}
