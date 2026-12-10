package app.aaps.plugins.assistant

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File

internal class AssistantCaptureActions(
    val cameraPending: Boolean,
    val camera: () -> Unit,
    val gallery: () -> Unit,
    val microphone: () -> Unit
)

@Composable
internal fun rememberAssistantCaptureActions(
    cameraPhoto: String?,
    uiLanguageTag: String,
    onImage: (Uri, String?) -> Unit,
    onSpeech: (String) -> Unit,
    onError: (Int) -> Unit
): AssistantCaptureActions {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var pendingCameraPhoto by rememberSaveable { mutableStateOf<String?>(null) }
    val activeCameraFiles by rememberUpdatedState(listOfNotNull(cameraPhoto, pendingCameraPhoto))
    DisposableEffect(activity) {
        onDispose {
            if (activity?.isChangingConfigurations != true) {
                activeCameraFiles.forEach { cameraFile(context, it).delete() }
            }
        }
    }

    val cameraContract = remember {
        object : ActivityResultContracts.TakePicture() {
            override fun createIntent(context: Context, input: Uri): Intent = super.createIntent(context, input).apply {
                clipData = ClipData.newRawUri("Meal photo", input)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
        }
    }
    val takePhoto = rememberLauncherForActivityResult(cameraContract) { success ->
        val filename = pendingCameraPhoto
        pendingCameraPhoto = null
        if (filename != null) {
            val file = cameraFile(context, filename)
            val uri = cameraPhotoUri(context, file)
            context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            if (success && file.length() > 0) onImage(uri, filename)
            else {
                file.delete()
                if (success) onError(R.string.assistant_camera_error)
            }
        }
    }
    fun openCamera() {
        try {
            val directory = File(context.cacheDir, CAMERA_PHOTOS_DIRECTORY)
            check(directory.isDirectory || directory.mkdirs())
            val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            directory.listFiles()?.filter { it.name != cameraPhoto && it.lastModified() < cutoff }?.forEach { it.delete() }
            val file = File.createTempFile("meal-", ".jpg", directory)
            pendingCameraPhoto = file.name
            takePhoto.launch(cameraPhotoUri(context, file))
        } catch (_: Exception) {
            pendingCameraPhoto?.let { cameraFile(context, it).delete() }
            pendingCameraPhoto = null
            onError(R.string.assistant_camera_error)
        }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) openCamera()
        else onError(R.string.assistant_camera_permission)
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { onImage(it, null) }
    }
    val recognizer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val words = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!words.isNullOrBlank()) {
                onSpeech(words)
            }
        }
    }

    return AssistantCaptureActions(
        cameraPending = pendingCameraPhoto != null,
        camera = {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamera()
            else cameraPermission.launch(Manifest.permission.CAMERA)
        },
        gallery = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        microphone = {
            try {
                recognizer.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, uiLanguageTag))
            } catch (_: ActivityNotFoundException) {
                onError(R.string.assistant_speech_error)
            }
        }
    )
}

private const val CAMERA_PHOTOS_DIRECTORY = "assistant-camera"

internal fun cameraFile(context: Context, name: String): File =
    File(File(context.cacheDir, CAMERA_PHOTOS_DIRECTORY), name)

private fun cameraPhotoUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
