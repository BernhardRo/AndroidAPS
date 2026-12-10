package app.aaps.plugins.assistant

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Card
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import app.aaps.core.ui.compose.AapsSpacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class SearchMeal(val turn: MealTurn, val media: MealMedia?)

@Composable
internal fun AssistantSearch(
    query: String,
    onQueryChange: (String) -> Unit,
    plugin: AssistantPlugin,
    documentation: (String) -> String,
    onMeal: (SearchMeal) -> Unit,
    localResults: @Composable () -> Unit
) {
    val context = LocalContext.current
    val provider = plugin.selectedProvider()
    val ready = plugin.hasConnection(provider) && validAssistantModelId(plugin.model(provider))
    val language = LocalConfiguration.current.locales[0]?.toLanguageTag() ?: "en"
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()
    var history by remember { mutableStateOf(emptyList<MealTurn>()) }
    var pending by remember { mutableStateOf<String?>(null) }
    var showChat by remember { mutableStateOf(false) }
    var attachment by rememberSaveable { mutableStateOf<Uri?>(null) }
    var cameraPhoto by rememberSaveable { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val busy = pending != null
    val currentQuery by rememberUpdatedState(query)

    fun clearAttachment() {
        cameraPhoto?.let { cameraFile(context, it).delete() }
        cameraPhoto = null
        attachment = null
    }

    val capture = rememberAssistantCaptureActions(
        cameraPhoto = cameraPhoto,
        uiLanguageTag = language,
        onImage = { uri, file ->
            clearAttachment()
            attachment = uri
            cameraPhoto = file
            error = null
        },
        onSpeech = { words -> onQueryChange(listOf(query.trim(), words).filter(String::isNotEmpty).joinToString(" ").take(2000)) },
        onError = { error = context.getString(it) }
    )

    fun send() {
        if (!ready || busy || (query.isBlank() && attachment == null)) return
        val submittedQuery = query
        val message = submittedQuery.trim().take(2000)
        val photo = attachment
        val priorTurns = history
        val sources = documentation(query)
        pending = message
        error = null
        showChat = true
        keyboard?.hide()
        scope.launch {
            try {
                val media = photo?.let {
                    try {
                        withContext(Dispatchers.IO) { readMealMedia(context.contentResolver, it, audio = false) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        error = context.getString(R.string.assistant_media_error)
                        return@launch
                    }
                }
                val answer = plugin.askFromSearch(provider, message, media, priorTurns, language, sources)
                val turn = MealTurn(message, answer)
                if (currentQuery == submittedQuery) onQueryChange("")
                clearAttachment()
                if (answer.isMeal) onMeal(SearchMeal(turn, media))
                else history = (priorTurns + turn).takeLast(20)
            } catch (e: CancellationException) {
                throw e
            } catch (e: MealAnalysisFailure) {
                error = when (e.status) {
                    401, 403 -> context.getString(R.string.assistant_auth_error)
                    429 -> context.getString(R.string.assistant_limit_error)
                    else -> context.getString(R.string.assistant_review_failed)
                }
            } catch (_: Exception) {
                error = context.getString(R.string.assistant_review_failed)
            } finally {
                pending = null
            }
        }
    }

    LaunchedEffect(history.size, pending, showChat) {
        if (showChat) listState.scrollToItem((history.size * 2 + if (pending != null) 1 else 0).coerceAtLeast(0))
    }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = AapsSpacing.medium),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = capture.camera, enabled = ready && !busy && !capture.cameraPending) {
                Icon(Icons.Default.PhotoCamera, stringResource(R.string.assistant_camera))
            }
            IconButton(onClick = capture.gallery, enabled = ready && !busy) {
                Icon(Icons.Default.PhotoLibrary, stringResource(R.string.assistant_image))
            }
            Column(Modifier.weight(1f)) {
                if (attachment != null) Text(stringResource(R.string.assistant_photo_attached), style = MaterialTheme.typography.labelSmall)
            }
            if (attachment != null) IconButton(onClick = ::clearAttachment, enabled = !busy) {
                Icon(Icons.Default.Close, stringResource(R.string.assistant_remove_media))
            }
            IconButton(onClick = capture.microphone, enabled = ready && !busy) {
                Icon(Icons.Default.Mic, stringResource(R.string.assistant_speech))
            }
            FilledIconButton(onClick = ::send, enabled = ready && !busy && (query.isNotBlank() || attachment != null)) {
                Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.assistant_send, provider.label))
            }
        }
        Text(
            stringResource(if (ready) R.string.assistant_search_sharing else R.string.assistant_review_connection, provider.label),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = AapsSpacing.extraLarge)
        )
        if (history.isNotEmpty() || showChat || busy) Row(
            modifier = Modifier.padding(horizontal = AapsSpacing.extraLarge),
            horizontalArrangement = Arrangement.spacedBy(AapsSpacing.small)
        ) {
            FilterChip(selected = !showChat, onClick = { showChat = false }, label = { Text(stringResource(R.string.assistant_search_local)) })
            FilterChip(selected = showChat, onClick = { showChat = true }, label = { Text(stringResource(R.string.assistant_search_chat)) })
        }
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = AapsSpacing.extraLarge))
        }
        if (showChat) {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(AapsSpacing.extraLarge),
                verticalArrangement = Arrangement.spacedBy(AapsSpacing.large)
            ) {
                history.forEach { turn ->
                    item { AssistantUserMessage(turn.userText) }
                    item {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(AapsSpacing.large),
                                verticalArrangement = Arrangement.spacedBy(AapsSpacing.small)
                            ) {
                                Text(provider.label, style = MaterialTheme.typography.titleSmall)
                                SelectionContainer { SearchAnswerText(turn.response.reasoning) }
                                turn.response.followUp?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                            }
                        }
                    }
                }
                pending?.let { message -> item { AssistantUserMessage(message) } }
                item {
                    if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        } else localResults()
    }
}

@Composable
private fun SearchAnswerText(text: String) {
    val linkStyle = TextLinkStyles(style = SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline))
    Text(buildAnnotatedString {
        var offset = 0
        documentationLink.findAll(text).forEach { match ->
            val url = match.value.trimEnd('.')
            append(text.substring(offset, match.range.first))
            withLink(LinkAnnotation.Url(url, styles = linkStyle)) { append(url) }
            offset = match.range.first + url.length
        }
        append(text.substring(offset))
    })
}
