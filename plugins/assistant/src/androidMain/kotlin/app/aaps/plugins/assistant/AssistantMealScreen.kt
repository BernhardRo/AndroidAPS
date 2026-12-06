package app.aaps.plugins.assistant

import android.app.Activity
import android.content.ContentResolver
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.aaps.core.data.model.CarbsType
import app.aaps.core.interfaces.bolus.ExtendedCarbInput
import app.aaps.core.interfaces.utils.HardLimits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssistantMealScreen(
    plugin: AssistantPlugin,
    maxCarbs: Int,
    onBack: () -> Unit,
    onReviewInWizard: (Int, CarbsType?, ExtendedCarbInput?) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var provider by remember { mutableStateOf(plugin.selectedProvider()) }
    var model by remember { mutableStateOf(plugin.model(provider)) }
    var key by remember { mutableStateOf("") }
    var connected by remember { mutableStateOf(plugin.hasKey(provider)) }
    var showSettings by remember { mutableStateOf(!connected) }
    var meal by remember { mutableStateOf("") }
    var attachment by remember { mutableStateOf<Uri?>(null) }
    var audioAttachment by remember { mutableStateOf(false) }
    var attachmentPending by remember { mutableStateOf(false) }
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

    fun selectAttachment(uri: Uri, audio: Boolean) {
        attachment = uri
        audioAttachment = audio
        attachmentPending = true
        estimate = null
        error = ""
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

    val scroll = rememberScrollState()
    LaunchedEffect(history.size) {
        if (history.isNotEmpty()) {
            withFrameNanos { }
            scroll.animateScrollTo(scroll.maxValue)
        }
    }

    val grams = reviewedGrams.toIntOrNull()?.takeIf { it in 0..maxCarbs }
    val selectedType = carbType
    val manual = if (custom && grams != null) {
        ExtendedCarbInput(extendedGrams.toIntOrNull() ?: 0, extendedDelay.toIntOrNull() ?: -1, extendedHours.toIntOrNull() ?: 0)
            .takeIf { it.isValidFor(grams - 1) }
    } else null
    val result = estimate
    Scaffold(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().imePadding(),
        bottomBar = {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HorizontalDivider()
                when {
                    busy -> Text(stringResource(R.string.assistant_busy))
                    result?.grams == null -> Text(stringResource(R.string.assistant_result_empty))
                    grams != null -> {
                        Text(stringResource(R.string.assistant_result_grams, grams), style = MaterialTheme.typography.titleMedium)
                        result.range?.let { Text(stringResource(R.string.assistant_result_range, it.first, it.last)) }
                        when {
                            manual != null -> Text(stringResource(
                                R.string.assistant_split, grams - manual.grams, manual.grams, manual.delayMinutes, manual.durationHours
                            ))
                            !custom && selectedType != null && selectedType != CarbsType.BREAD -> Text(stringResource(
                                R.string.assistant_split, selectedType.carbsNow(grams), selectedType.eCarbs(grams),
                                selectedType.eCarbsDelayMinutes, selectedType.eCarbsDurationHours
                            ))
                        }
                    }
                }
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy && !attachmentPending && meal.isBlank() && result?.grams != null && grams != null &&
                        (if (custom) manual != null else selectedType != null),
                    onClick = {
                        if (grams != null) {
                            if (manual != null) onReviewInWizard(grams - manual.grams, null, manual)
                            else if (!custom && selectedType != null) onReviewInWizard(grams, selectedType, null)
                        }
                    }
                ) { Text(stringResource(R.string.assistant_use)) }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(scroll).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TextButton(onClick = onBack) { Text(stringResource(R.string.assistant_back)) }
            Text(stringResource(R.string.assistant_title), style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = { showSettings = !showSettings }, enabled = !busy) {
                Text(stringResource(R.string.assistant_connection))
            }
            if (showSettings) {
                Text(stringResource(R.string.assistant_provider))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistantProvider.entries.forEach { option ->
                        FilterChip(
                            selected = option == provider,
                            enabled = !busy,
                            onClick = {
                                if (provider != option) {
                                    provider = option
                                    model = plugin.model(option)
                                    connected = plugin.hasKey(option)
                                    key = ""
                                    estimate = null
                                    history = emptyList()
                                    error = ""
                                    if (audioAttachment && option != AssistantProvider.GOOGLE) {
                                        attachment = null
                                        audioAttachment = false
                                        attachmentPending = false
                                    }
                                }
                            },
                            label = { Text(option.label) }
                        )
                    }
                }
                OutlinedTextField(
                    value = model, onValueChange = { model = it.take(120) },
                    label = { Text(stringResource(R.string.assistant_model)) },
                    enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = key, onValueChange = { key = it.take(2048) },
                    label = { Text(stringResource(if (connected) R.string.assistant_replace_key else R.string.assistant_key)) },
                    enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation()
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !busy && (connected || key.isNotBlank()),
                        onClick = {
                            busy = true
                            error = ""
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { plugin.saveConnection(provider, model.trim(), key.trim()) }
                                    connected = true
                                    showSettings = false
                                    key = ""
                                    estimate = null
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    error = context.getString(R.string.assistant_settings_error)
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    ) { Text(stringResource(R.string.assistant_save)) }
                    if (connected) {
                        TextButton(
                            enabled = !busy,
                            onClick = {
                                busy = true
                                error = ""
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) { plugin.disconnect(provider) }
                                        connected = false
                                        key = ""
                                        estimate = null
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        error = context.getString(R.string.assistant_settings_error)
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        ) { Text(stringResource(R.string.assistant_disconnect)) }
                    }
                }
                HorizontalDivider()
            }
            if (history.isNotEmpty()) {
                HorizontalDivider()
                Text(stringResource(R.string.assistant_history), style = MaterialTheme.typography.titleMedium)
                history.forEach { turn ->
                    Text(stringResource(R.string.assistant_you), style = MaterialTheme.typography.labelLarge)
                    Text(turn.userText.ifBlank { stringResource(R.string.assistant_attachment_turn) })
                    Text(provider.label, style = MaterialTheme.typography.labelLarge)
                    turn.response.grams?.let { Text(stringResource(R.string.assistant_result_grams, it)) }
                    MealEstimateDetails(turn.response)
                    Text(turn.response.reasoning)
                    turn.response.followUp?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                }
            }
            OutlinedTextField(
                value = meal,
                onValueChange = {
                    meal = it.take(MAX_MEAL_CHARS)
                },
                enabled = !busy, minLines = 3, maxLines = 6, modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(if (history.isEmpty()) R.string.assistant_input else R.string.assistant_reply)) }
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    enabled = !busy,
                    onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                ) { Text(stringResource(R.string.assistant_image)) }
                TextButton(
                    enabled = !busy,
                    onClick = {
                        try {
                            recognizer.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(
                                RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                            ))
                        } catch (_: android.content.ActivityNotFoundException) {
                            error = context.getString(R.string.assistant_speech_error)
                        }
                    }
                ) { Text(stringResource(R.string.assistant_speech)) }
                if (provider == AssistantProvider.GOOGLE) {
                    TextButton(enabled = !busy, onClick = { audioPicker.launch("audio/*") }) {
                        Text(stringResource(R.string.assistant_audio))
                    }
                }
            }
            if (attachment != null) {
                Text(stringResource(if (audioAttachment) R.string.assistant_audio_attached else R.string.assistant_photo_attached))
                TextButton(
                    enabled = !busy,
                    onClick = {
                        attachment = null
                        audioAttachment = false
                        attachmentPending = false
                        estimate = null
                    }
                ) { Text(stringResource(R.string.assistant_remove_media)) }
            }

            Text(stringResource(if (connected) R.string.assistant_share else R.string.assistant_no_key))
            Button(
                enabled = connected && !showSettings && !busy && (meal.isNotBlank() || attachmentPending),
                onClick = {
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
                                plugin.analyze(provider, submittedText, media, previousTurns, Locale.getDefault().toLanguageTag())
                            }
                            history = (previousTurns + MealTurn(submittedText, answer)).takeLast(20)
                            meal = ""
                            attachmentPending = false
                            estimate = answer
                            reviewedGrams = answer.grams?.toString().orEmpty()
                            carbType = answer.suggestedType
                            custom = false
                            extendedGrams = ""
                            extendedDelay = ""
                            extendedHours = ""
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
            ) { Text(stringResource(R.string.assistant_send, provider.label)) }
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)

            result?.let {
                HorizontalDivider()
                if (it.grams == null) {
                    Text(stringResource(R.string.assistant_no_estimate))
                } else {
                    Text(stringResource(R.string.assistant_review))
                    OutlinedTextField(
                        value = reviewedGrams,
                        onValueChange = { reviewedGrams = it.filter { char -> char in '0'..'9' }.take(4) },
                        label = { Text(stringResource(R.string.assistant_grams)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = grams == null,
                        supportingText = if (grams == null) {
                            { Text(stringResource(R.string.assistant_too_many, maxCarbs)) }
                        } else null,
                        singleLine = true
                    )
                    TextButton(onClick = { custom = !custom }) {
                        Text(stringResource(if (custom) R.string.assistant_use_type else R.string.assistant_custom))
                    }
                    if (custom) {
                        Text(stringResource(
                            R.string.assistant_custom_limits,
                            ExtendedCarbInput.MAX_DELAY_MINUTES, HardLimits.MAX_CARBS_DURATION_HOURS.toInt()
                        ))
                        ExtendedCarbField(extendedGrams, { extendedGrams = it }, R.string.assistant_extended_grams)
                        ExtendedCarbField(extendedDelay, { extendedDelay = it }, R.string.assistant_extended_delay)
                        ExtendedCarbField(extendedHours, { extendedHours = it }, R.string.assistant_extended_hours)
                    } else {
                        Text(stringResource(R.string.assistant_meal_type))
                        Text(stringResource(
                            if (it.suggestedType == null) R.string.assistant_choose_type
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
private fun MealEstimateDetails(estimate: MealEstimate) {
    estimate.range?.let { Text(stringResource(R.string.assistant_result_range, it.first, it.last)) }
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
}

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

private const val MAX_MEAL_CHARS = 2000
private const val MAX_ATTACHMENT_BYTES = 5 * 1024 * 1024
private const val MAX_IMAGE_EDGE = 1600
private class MealMediaFailure : Exception()

private fun readMealMedia(resolver: ContentResolver, uri: Uri, audio: Boolean): MealMedia {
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
    if (audio) {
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

    // Re-encode the photo to bound dimensions and strip metadata before uploading it.
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))) { decoder, info, _ ->
        val width = info.size.width
        val height = info.size.height
        val scale = MAX_IMAGE_EDGE.toFloat() / maxOf(width, height)
        if (scale < 1f) decoder.setTargetSize((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
    return try {
        val output = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, output))
        MealMedia("image/jpeg", output.toByteArray())
    } finally {
        bitmap.recycle()
    }
}
