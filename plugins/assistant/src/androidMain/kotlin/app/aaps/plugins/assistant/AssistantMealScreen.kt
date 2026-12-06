package app.aaps.plugins.assistant

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import app.aaps.core.data.model.CarbsType
import app.aaps.core.interfaces.bolus.ExtendedCarbInput
import app.aaps.core.interfaces.utils.HardLimits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AssistantMealScreen(
    plugin: AssistantPlugin,
    maxCarbs: Int,
    onBack: () -> Unit,
    onReviewInWizard: (Int, CarbsType?, ExtendedCarbInput?) -> Unit
) {
    val context = LocalContext.current
    val uiLanguageTag = LocalConfiguration.current.locales[0]?.toLanguageTag() ?: "en"
    val scope = rememberCoroutineScope()
    val activity = LocalActivity.current
    val provider = remember(plugin) { plugin.selectedProvider() }
    val connected = remember(plugin, provider) { plugin.hasConnection(provider) }
    var meal by remember { mutableStateOf("") }
    var attachment by rememberSaveable { mutableStateOf<Uri?>(null) }
    var audioAttachment by rememberSaveable { mutableStateOf(false) }
    var attachmentPending by rememberSaveable { mutableStateOf(false) }
    var cameraPhoto by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCameraPhoto by rememberSaveable { mutableStateOf<String?>(null) }
    var estimate by remember { mutableStateOf<MealEstimate?>(null) }
    var history by remember { mutableStateOf(emptyList<MealTurn>()) }
    var reviewedGrams by remember { mutableStateOf("") }
    var carbType by remember { mutableStateOf<CarbsType?>(null) }
    var custom by remember { mutableStateOf(false) }
    var extendedGrams by remember { mutableStateOf("") }
    var extendedDelay by remember { mutableStateOf("") }
    var extendedHours by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    val activeCameraFiles by rememberUpdatedState(listOfNotNull(cameraPhoto, pendingCameraPhoto))
    DisposableEffect(activity) {
        onDispose {
            if (activity?.isChangingConfigurations != true) {
                activeCameraFiles.forEach { cameraFile(context, it).delete() }
            }
        }
    }

    fun selectAttachment(uri: Uri, audio: Boolean, capturedFile: String? = null) {
        cameraPhoto?.takeIf { it != capturedFile }?.let { cameraFile(context, it).delete() }
        cameraPhoto = capturedFile
        attachment = uri
        audioAttachment = audio
        attachmentPending = true
        estimate = null
        error = ""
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
            if (success && file.length() > 0) selectAttachment(uri, audio = false, capturedFile = filename)
            else {
                file.delete()
                if (success) error = context.getString(R.string.assistant_camera_error)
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
            error = context.getString(R.string.assistant_camera_error)
        }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) openCamera()
        else error = context.getString(R.string.assistant_camera_permission)
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { selectAttachment(it, false) }
    }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { selectAttachment(it, true) }
    }
    val recognizer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val words = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!words.isNullOrBlank()) {
                meal = listOf(meal.trim(), words).filter(String::isNotEmpty).joinToString(" ").take(MAX_MEAL_CHARS)
                estimate = null
            }
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(history) {
        // One intro item, then a user message and an assistant response for each turn.
        if (history.isNotEmpty()) listState.scrollToItem(history.size * 2)
    }

    val focusManager = LocalFocusManager.current
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    fun sendMeal() {
        focusManager.clearFocus()
        busy = true
        estimate = null
        error = ""
        val selectedAttachment = attachment
        val isAudio = audioAttachment
        val submittedText = meal.trim()
        val previousTurns = history
        scope.launch {
            try {
                val answer = withContext(Dispatchers.IO) {
                    val media = selectedAttachment?.let {
                        try {
                            readMealMedia(context.contentResolver, it, isAudio)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            throw MealMediaFailure()
                        }
                    }
                    plugin.analyze(provider, submittedText, media, previousTurns, uiLanguageTag)
                }
                history = (previousTurns + MealTurn(submittedText, answer)).takeLast(20)
                meal = ""
                attachmentPending = false
                estimate = answer
                val suggested = answer.suggestedExtendedCarbs
                reviewedGrams = answer.grams?.let { it - (suggested?.grams ?: 0) }?.toString().orEmpty()
                carbType = answer.suggestedType
                custom = suggested != null
                extendedGrams = suggested?.grams?.toString().orEmpty()
                extendedDelay = suggested?.delayMinutes?.toString().orEmpty()
                extendedHours = suggested?.durationHours?.toString().orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (_: MealMediaFailure) {
                error = context.getString(R.string.assistant_media_error)
            } catch (e: MealAnalysisFailure) {
                error = when (e.status) {
                    401, 403 -> context.getString(R.string.assistant_auth_error)
                    429      -> context.getString(R.string.assistant_limit_error)
                    else     -> context.getString(R.string.assistant_http_error, e.status)
                }
            } catch (_: Exception) {
                error = context.getString(R.string.assistant_bad_result)
            } finally {
                busy = false
            }
        }
    }

    // Presets use the meal amount as the wizard input. Custom eCarbs use the immediate amount.
    val preset = carbType.takeUnless { custom }
    val enteredGrams = reviewedGrams.toIntOrNull()
    val extendedAmount = extendedGrams.toIntOrNull() ?: 0
    val now = enteredGrams?.let { preset?.carbsNow(it) ?: it }
    val maxNow = if (custom) (maxCarbs - extendedAmount).coerceAtLeast(0) else preset?.carbsNow(maxCarbs) ?: maxCarbs
    val validNow = enteredGrams != null && now != null && now in 0..maxNow && (custom || enteredGrams in 0..maxCarbs)
    val manual = if (custom && now != null && now > 0) {
        ExtendedCarbInput(extendedAmount, extendedDelay.toIntOrNull() ?: -1, extendedHours.toIntOrNull() ?: 0)
            .takeIf { it.isValidFor(maxCarbs - now) }
    } else null
    val result = estimate
    Scaffold(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().imePadding(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.assistant_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.assistant_back))
                    }
                }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 2.dp) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    if (busy) {
                        Text(
                            stringResource(R.string.assistant_busy), modifier = Modifier.padding(vertical = 4.dp),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)

                    if (attachment != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(if (audioAttachment) R.string.assistant_audio_attached else R.string.assistant_photo_attached),
                                style = MaterialTheme.typography.bodySmall
                            )
                            IconButton(
                                enabled = !busy,
                                onClick = {
                                    cameraPhoto?.let { cameraFile(context, it).delete() }
                                    cameraPhoto = null
                                    attachment = null
                                    audioAttachment = false
                                    attachmentPending = false
                                    estimate = null
                                }
                            ) { Icon(Icons.Filled.Close, stringResource(R.string.assistant_remove_media)) }
                        }
                    }

                    OutlinedTextField(
                        value = meal,
                        onValueChange = { meal = it.take(MAX_MEAL_CHARS) },
                        enabled = !busy,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        label = { Text(stringResource(if (history.isEmpty()) R.string.assistant_input else R.string.assistant_reply)) }
                    )
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            enabled = !busy && pendingCameraPhoto == null,
                            onClick = {
                                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamera()
                                else cameraPermission.launch(Manifest.permission.CAMERA)
                            }
                        ) { Icon(Icons.Filled.PhotoCamera, stringResource(R.string.assistant_camera)) }
                        IconButton(
                            enabled = !busy,
                            onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                        ) { Icon(Icons.Filled.PhotoLibrary, stringResource(R.string.assistant_image)) }
                        if (provider == AssistantProvider.GOOGLE) {
                            IconButton(enabled = !busy, onClick = { audioPicker.launch("audio/*") }) {
                                Icon(Icons.Filled.AudioFile, stringResource(R.string.assistant_audio))
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        IconButton(
                            enabled = !busy,
                            onClick = {
                                try {
                                    recognizer.launch(
                                        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, uiLanguageTag)
                                    )
                                } catch (_: android.content.ActivityNotFoundException) {
                                    error = context.getString(R.string.assistant_speech_error)
                                }
                            }
                        ) { Icon(Icons.Filled.Mic, stringResource(R.string.assistant_speech)) }
                        FilledIconButton(
                            enabled = connected && !busy && (meal.isNotBlank() || attachmentPending),
                            onClick = ::sendMeal
                        ) { Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.assistant_send, provider.label)) }
                    }

                    if (!keyboardVisible && result?.grams != null) {
                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        if (validNow && now != null && enteredGrams != null) {
                            Text(stringResource(R.string.assistant_result_now, now), style = MaterialTheme.typography.titleSmall)
                            if (manual != null) {
                                Text(
                                    stringResource(R.string.assistant_ecarbs_summary, manual.grams, manual.delayMinutes, manual.durationHours),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            } else if (preset != null && preset != CarbsType.BREAD) {
                                Text(stringResource(
                                    R.string.assistant_ecarbs_summary, preset.eCarbs(enteredGrams), preset.eCarbsDelayMinutes, preset.eCarbsDurationHours
                                ), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Button(
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy && !attachmentPending && meal.isBlank() && validNow &&
                                (manual != null || preset != null),
                            onClick = {
                                if (validNow && enteredGrams != null) {
                                    if (manual != null) onReviewInWizard(enteredGrams, null, manual)
                                    else if (preset != null) onReviewInWizard(enteredGrams, preset, null)
                                }
                            }
                        ) { Text(stringResource(R.string.assistant_use)) }
                    }
                }
            }
        }
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Text(
                    stringResource(if (connected) R.string.assistant_share else R.string.assistant_no_key),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            history.forEach { turn ->
                item { MealChatMessage(turn.userText) }
                item { MealResultCard(turn.response, provider.label) }
            }
            if (result?.grams != null) item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.assistant_review))
                    OutlinedTextField(
                        value = now?.toString().orEmpty(),
                        onValueChange = { input ->
                            val digits = input.filter { it in '0'..'9' }.take(4)
                            val newNow = digits.toIntOrNull()
                            if (newNow != now || !validNow) {
                                reviewedGrams = if (newNow != null && preset != null) preset.mealGramsForNow(newNow).toString() else digits
                            }
                        },
                        label = { Text(stringResource(R.string.assistant_grams_now)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = !validNow,
                        supportingText = if (!validNow) {
                            { Text(stringResource(R.string.assistant_too_many, maxNow)) }
                        } else null,
                        singleLine = true
                    )
                    TextButton(onClick = {
                        if (enteredGrams != null) {
                            if (custom) {
                                reviewedGrams = (enteredGrams + extendedAmount).toString()
                            } else if (extendedAmount < enteredGrams) {
                                reviewedGrams = (enteredGrams - extendedAmount).toString()
                            } else {
                                extendedGrams = ""
                            }
                        }
                        custom = !custom
                    }) {
                        Text(stringResource(if (custom) R.string.assistant_use_type else R.string.assistant_custom))
                    }
                    if (custom) {
                        Text(stringResource(
                            R.string.assistant_custom_limits,
                            maxCarbs, ExtendedCarbInput.MAX_DELAY_MINUTES, HardLimits.MAX_CARBS_DURATION_HOURS.toInt()
                        ))
                        ExtendedCarbField(extendedGrams, { extendedGrams = it }, R.string.assistant_extended_grams)
                        ExtendedCarbField(extendedDelay, { extendedDelay = it }, R.string.assistant_extended_delay)
                        ExtendedCarbField(extendedHours, { extendedHours = it }, R.string.assistant_extended_hours)
                    } else {
                        Text(stringResource(R.string.assistant_meal_type))
                        Text(stringResource(
                            if (result.suggestedType == null) R.string.assistant_choose_type
                            else R.string.assistant_suggested_type
                        ))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CarbsType.entries.forEach { type ->
                                val label = when (type) {
                                    CarbsType.BREAD -> R.string.assistant_bread
                                    CarbsType.CAKE  -> R.string.assistant_cake
                                    CarbsType.PIZZA -> R.string.assistant_pizza
                                }
                                FilterChip(selected = type == carbType, onClick = { carbType = type }, label = { Text(stringResource(label)) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MealChatMessage(message: String) {
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Surface(
            modifier = Modifier.padding(start = 32.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.secondaryContainer
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(stringResource(R.string.assistant_you), style = MaterialTheme.typography.labelMedium)
                Text(message.ifBlank { stringResource(R.string.assistant_attachment_turn) })
            }
        }
    }
}

@Composable
private fun MealResultCard(estimate: MealEstimate, providerLabel: String) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(providerLabel, style = MaterialTheme.typography.titleSmall)
            Text(estimate.reasoning)
            if (estimate.grams != null) {
                HorizontalDivider()
                MealEstimateDetails(estimate)
            } else {
                Text(stringResource(R.string.assistant_no_estimate), style = MaterialTheme.typography.bodySmall)
            }
            estimate.followUp?.let { question ->
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primaryContainer) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                        Text(stringResource(R.string.assistant_follow_up_label), style = MaterialTheme.typography.labelLarge)
                        Text(question)
                    }
                }
            }
        }
    }
}

@Composable
private fun MealEstimateDetails(estimate: MealEstimate) {
    val gi = when (estimate.glycemicIndex) {
        GlycemicIndex.LOW    -> R.string.assistant_gi_low
        GlycemicIndex.MEDIUM -> R.string.assistant_gi_medium
        GlycemicIndex.HIGH   -> R.string.assistant_gi_high
        null                 -> R.string.assistant_unknown
    }
    val absorption = when (estimate.absorption) {
        CarbAbsorption.FAST    -> R.string.assistant_absorption_fast
        CarbAbsorption.NORMAL  -> R.string.assistant_absorption_normal
        CarbAbsorption.DELAYED -> R.string.assistant_absorption_delayed
        null                   -> R.string.assistant_unknown
    }
    val eCarbs = when (estimate.eCarbsPotentiallyUseful) {
        true  -> R.string.assistant_ecarbs_potentially_useful
        false -> R.string.assistant_ecarbs_not_indicated
        null  -> R.string.assistant_unknown
    }
    Text(stringResource(R.string.assistant_result_gi, stringResource(gi)))
    Text(stringResource(R.string.assistant_result_absorption, stringResource(absorption)))
    Text(stringResource(R.string.assistant_result_ecarbs, stringResource(eCarbs)))
    val total = estimate.grams
    val suggested = estimate.suggestedExtendedCarbs
    if (total != null && suggested != null) {
        Text(stringResource(R.string.assistant_ecarbs_ai_suggestion), style = MaterialTheme.typography.labelLarge)
        Text(stringResource(R.string.assistant_split, total - suggested.grams, suggested.grams, suggested.delayMinutes, suggested.durationHours))
    }
}

// Round up to the smallest preset input that produces the edited immediate grams.
internal fun CarbsType.mealGramsForNow(gramsNow: Int): Int =
    (gramsNow * 100 + carbsPercent - 1) / carbsPercent

@Composable
private fun ExtendedCarbField(value: String, onChange: (String) -> Unit, label: Int) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter { char -> char in '0'..'9' }.take(4)) },
        label = { Text(stringResource(label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
    )
}

private const val CAMERA_PHOTOS_DIRECTORY = "assistant-camera"
private const val MAX_MEAL_CHARS = 2000
private const val MAX_ATTACHMENT_BYTES = 5 * 1024 * 1024
private const val MAX_IMAGE_EDGE = 1600
private class MealMediaFailure : Exception()

private fun cameraFile(context: Context, name: String): File =
    File(File(context.cacheDir, CAMERA_PHOTOS_DIRECTORY), name)

private fun cameraPhotoUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

private fun readMealMedia(resolver: ContentResolver, uri: Uri, audio: Boolean): MealMedia {
    if (audio) return readMealAudio(resolver, uri)

    // Decode at the upload dimensions and re-encode so even large camera photos carry no metadata.
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
        val width = info.size.width
        val height = info.size.height
        val scale = MAX_IMAGE_EDGE.toFloat() / maxOf(width, height)
        if (scale < 1f) decoder.setTargetSize((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
    return try {
        val output = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, output))
        check(output.size() <= MAX_ATTACHMENT_BYTES)
        MealMedia("image/jpeg", output.toByteArray())
    } finally {
        bitmap.recycle()
    }
}

private fun readMealAudio(resolver: ContentResolver, uri: Uri): MealMedia {
    val input = resolver.openInputStream(uri) ?: throw MealMediaFailure()
    val bytes = input.use { stream ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val read = stream.read(buffer)
            if (read == -1) break
            require(output.size() + read <= MAX_ATTACHMENT_BYTES)
            output.write(buffer, 0, read)
        }
        output.toByteArray()
    }
    require(bytes.isNotEmpty() && bytes.size <= MAX_ATTACHMENT_BYTES)
    val type = when (resolver.getType(uri)) {
            "audio/wav", "audio/x-wav"                 -> "audio/wav"
            "audio/mp3", "audio/mpeg"                  -> "audio/mp3"
            "audio/aac"                               -> "audio/aac"
            "audio/m4a", "audio/x-m4a", "audio/mp4"    -> "audio/m4a"
            "audio/ogg"                                -> "audio/ogg"
            "audio/flac", "audio/x-flac"                -> "audio/flac"
            else                                       -> throw MealMediaFailure()
    }
    return MealMedia(type, bytes)
}
