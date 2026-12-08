package app.aaps.plugins.assistant

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTopAppBar
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.time.Instant
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class DisplayedReviewTurn(val turn: AssistantReviewTurn, val reportFile: File?)

@Composable
internal fun AssistantReviewScreen(plugin: AssistantPlugin, onBack: () -> Unit) {
    val context = LocalContext.current
    val provider = plugin.selectedProvider()
    val ready = plugin.isEnabled() && plugin.hasConnection(provider) && validAssistantModelId(plugin.model(provider))
    val language = LocalConfiguration.current.locales[0]?.toLanguageTag() ?: "en"
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    var days by remember { mutableIntStateOf(7) }
    var includeLoopDetails by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var turns by remember { mutableStateOf(emptyList<DisplayedReviewTurn>()) }
    var pending by remember { mutableStateOf<String?>(null) }
    var snapshot by remember { mutableStateOf<String?>(null) }
    var currentReport by remember { mutableStateOf<String?>(null) }
    var continuedFile by remember { mutableStateOf<File?>(null) }
    var loadingReport by remember { mutableStateOf(false) }
    var reports by remember { mutableStateOf(emptyList<File>()) }
    var showReports by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var reportToExport by rememberSaveable { mutableStateOf<File?>(null) }
    val locked = pending != null || loadingReport
    val started = turns.isNotEmpty() || continuedFile != null
    val analysisRequest = stringResource(R.string.assistant_review_start, days)

    LaunchedEffect(context) { reports = listAssistantReports(context) }
    LaunchedEffect(turns.size, pending, continuedFile, error) {
        if (turns.isNotEmpty() || pending != null || continuedFile != null || error != null) {
            val end = listState.layoutInfo.totalItemsCount - 1
            if (end >= 0) listState.animateScrollToItem(end)
        }
    }

    val exportHtml = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri ->
        val file = reportToExport
        reportToExport = null
        if (file != null && uri != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val output = context.contentResolver.openOutputStream(uri) ?: throw IOException()
                        output.use { destination -> file.inputStream().use { it.copyTo(destination) } }
                    }
                } catch (_: IOException) {
                    error = R.string.assistant_report_save_failed
                } catch (_: SecurityException) {
                    error = R.string.assistant_report_save_failed
                }
            }
        }
    }

    fun openReport(file: File) {
        error = if (openAssistantReport(context, file)) null else R.string.assistant_report_open_failed
    }

    fun resetChat() {
        turns = emptyList()
        draft = ""
        snapshot = null
        currentReport = null
        continuedFile = null
        error = null
    }

    fun send() {
        if (!ready || locked || (started && draft.isBlank())) return
        val entered = draft.trim()
        val message = if (started || entered.isBlank()) entered.ifBlank { analysisRequest } else "$analysisRequest\n$entered"
        val previousTurns = turns.map { it.turn }
        val previousReport = currentReport
        pending = message
        draft = ""
        error = null
        focusManager.clearFocus()
        scope.launch {
            try {
                val data = snapshot ?: if (continuedFile == null) plugin.reviewSnapshot(days, entered, includeLoopDetails) else null
                val input = buildReviewChatInput(data, previousReport, previousTurns, message)
                val reply = plugin.review(provider, input, language)
                val file = reply.report?.let { report ->
                    currentReport = assistantReportContext(report)
                    try {
                        saveAssistantReport(context, report, language)
                    } catch (_: IOException) {
                        error = R.string.assistant_review_store_failed
                        null
                    } catch (_: IllegalStateException) {
                        error = R.string.assistant_review_store_failed
                        null
                    }
                }
                snapshot = data
                turns = turns + DisplayedReviewTurn(AssistantReviewTurn(message, reply.message), file)
                if (file != null) {
                    reports = listAssistantReports(context)
                    if (previousReport == null) openReport(file)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ReviewInputUnavailable) {
                draft = entered
                error = when (e.reason) {
                    ReviewInputUnavailable.Reason.NO_PROFILE -> R.string.assistant_review_no_profile
                    ReviewInputUnavailable.Reason.NO_GLUCOSE -> R.string.assistant_review_no_glucose
                    ReviewInputUnavailable.Reason.TOO_LARGE -> R.string.assistant_review_too_large
                }
            } catch (e: MealAnalysisFailure) {
                draft = entered
                error = when {
                    e.status == 413 || e.code in setOf("context_length_exceeded", "input_too_large", "prompt_too_long") -> R.string.assistant_review_too_large
                    e.status == 429 -> R.string.assistant_limit_error
                    e.code == "output_token_limit" -> R.string.assistant_review_output_limit
                    else -> R.string.assistant_review_failed
                }
            } catch (_: InterruptedIOException) {
                draft = entered
                error = R.string.assistant_review_timeout
            } catch (_: Exception) {
                draft = entered
                error = R.string.assistant_review_failed
            } finally {
                pending = null
            }
        }
    }

    Scaffold(
        modifier = Modifier.imePadding(),
        topBar = {
            AapsTopAppBar(
                title = { Text(stringResource(R.string.assistant_review_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.assistant_back))
                    }
                },
                actions = {
                    if (started) TextButton(onClick = ::resetChat, enabled = !locked) {
                        Text(stringResource(R.string.assistant_review_new_chat))
                    }
                }
            )
        },
        bottomBar = {
            if (ready) Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = AapsSpacing.small) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(AapsSpacing.large),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium)
                ) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it.take(1000) },
                        modifier = Modifier.weight(1f),
                        label = { Text(stringResource(if (started) R.string.assistant_review_reply else R.string.assistant_review_question)) },
                        shape = MaterialTheme.shapes.large,
                        enabled = !locked,
                        maxLines = 4
                    )
                    FilledIconButton(onClick = ::send, enabled = !locked && (!started || draft.isNotBlank())) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            stringResource(if (started) R.string.assistant_send else R.string.assistant_review_send, provider.label)
                        )
                    }
                }
            }
        }
    ) { insets ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(insets),
            contentPadding = PaddingValues(AapsSpacing.extraLarge),
            verticalArrangement = Arrangement.spacedBy(AapsSpacing.large)
        ) {
            item {
                Text(
                    stringResource(if (!ready) R.string.assistant_review_connection else
                        if (continuedFile == null) R.string.assistant_review_sharing else R.string.assistant_review_report_sharing, provider.label),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (ready && !started) item {
                Column(verticalArrangement = Arrangement.spacedBy(AapsSpacing.small)) {
                    Text(stringResource(R.string.assistant_review_period), style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(AapsSpacing.small)) {
                        listOf(3, 7, 14).forEach { period ->
                            FilterChip(
                                selected = days == period,
                                onClick = {
                                    days = period
                                    error = null
                                },
                                label = { Text(stringResource(R.string.assistant_review_days, period)) },
                                enabled = !locked
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = includeLoopDetails, onCheckedChange = { includeLoopDetails = it }, enabled = !locked)
                        Text(stringResource(R.string.assistant_review_loop_details))
                    }
                }
            }
            if (reports.isNotEmpty()) item {
                TextButton(onClick = { showReports = !showReports }) {
                    Text(stringResource(if (showReports) R.string.assistant_report_hide else R.string.assistant_report_saved))
                }
            }
            if (showReports) reports.forEach { file ->
                item(key = file.name) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(AapsSpacing.medium)) {
                            val date = formattedReportDate(Instant.ofEpochMilli(file.lastModified()), Locale.forLanguageTag(language))
                            TextButton(onClick = { openReport(file) }) {
                                Text(stringResource(R.string.assistant_report_open, date))
                            }
                            if (ready) TextButton(
                                enabled = !locked,
                                onClick = {
                                    loadingReport = true
                                    error = null
                                    scope.launch {
                                        try {
                                            val report = readAssistantReportContext(file)
                                            resetChat()
                                            currentReport = report
                                            continuedFile = file
                                            showReports = false
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            error = R.string.assistant_review_report_failed
                                        } finally {
                                            loadingReport = false
                                        }
                                    }
                                }
                            ) { Text(stringResource(R.string.assistant_review_discuss)) }
                            TextButton(onClick = {
                                reportToExport = file
                                exportHtml.launch(file.name)
                            }) { Text(stringResource(R.string.assistant_report_export)) }
                        }
                    }
                }
            }
            continuedFile?.let { file ->
                item { TextButton(onClick = { openReport(file) }) { Text(stringResource(R.string.assistant_review_current_report)) } }
            }
            turns.forEach { displayed ->
                item { AssistantUserMessage(displayed.turn.user) }
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(AapsSpacing.large),
                            verticalArrangement = Arrangement.spacedBy(AapsSpacing.small)
                        ) {
                            Text(provider.label, style = MaterialTheme.typography.titleSmall)
                            SelectionContainer { Text(displayed.turn.assistant) }
                            displayed.reportFile?.let { file ->
                                TextButton(onClick = { openReport(file) }) { Text(stringResource(R.string.assistant_review_current_report)) }
                                Text(stringResource(R.string.assistant_review_check), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
            pending?.let { message -> item { AssistantUserMessage(message) } }
            if (locked) item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            error?.let { message -> item { Text(stringResource(message), color = MaterialTheme.colorScheme.error) } }
        }
    }
}
