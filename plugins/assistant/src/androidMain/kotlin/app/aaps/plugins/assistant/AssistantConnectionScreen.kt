package app.aaps.plugins.assistant

import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.aaps.core.ui.compose.AapsTopAppBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InterruptedIOException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun AssistantConnectionScreen(plugin: AssistantPlugin, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var provider by remember(plugin) { mutableStateOf(plugin.selectedProvider()) }
    var useAccount by remember(provider) { mutableStateOf(plugin.usesOpenAiAccount(provider)) }
    var model by remember(plugin, provider, useAccount) { mutableStateOf(plugin.model(provider, useAccount)) }
    var models by remember(provider, useAccount) { mutableStateOf<List<AssistantModel>?>(null) }
    var modelMenuOpen by remember(provider, useAccount) { mutableStateOf(false) }
    var reasoning by remember(plugin, provider) { mutableStateOf(plugin.reasoning(provider)) }
    var reasoningMenuOpen by remember(provider) { mutableStateOf(false) }
    var key by remember(provider) { mutableStateOf("") }
    var connected by remember(plugin, provider) { mutableStateOf(plugin.hasKey(provider)) }
    var busy by remember { mutableStateOf(false) }
    var error by remember(provider) { mutableStateOf<Int?>(null) }
    var chatGptModelFailure by remember(provider, useAccount) { mutableStateOf<MealAnalysisFailure?>(null) }
    var refreshingModels by remember { mutableStateOf(false) }
    var signingIn by remember { mutableStateOf(false) }
    var pendingJob by remember { mutableStateOf<Job?>(null) }
    var accounts by remember { mutableStateOf(plugin.openAiAccount.accounts()) }
    var activeAccount by remember { mutableStateOf(plugin.openAiAccount.activeAccount()) }

    fun updateConnection(errorMessage: Int = R.string.assistant_settings_error, action: suspend () -> Unit) {
        busy = true
        error = null
        chatGptModelFailure = null
        pendingJob = scope.launch {
            try {
                action()
            } catch (_: TimeoutCancellationException) {
                error = errorMessage
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = errorMessage
            } finally {
                refreshingModels = false
                signingIn = false
                busy = false
            }
        }
    }

    suspend fun loadChatGptModels() {
        refreshingModels = true
        try {
            models = withContext(Dispatchers.IO) { plugin.refreshModels(AssistantProvider.OPENAI, "", useAccount = true) }
        } catch (e: MealAnalysisFailure) {
            chatGptModelFailure = e
        } catch (e: CancellationException) {
            throw e
        } catch (_: InterruptedIOException) {
            error = R.string.assistant_chatgpt_models_timeout
        } catch (_: UnknownHostException) {
            error = R.string.assistant_chatgpt_models_dns
        } catch (_: SSLException) {
            error = R.string.assistant_chatgpt_models_tls
        } catch (_: Exception) {
            error = R.string.assistant_chatgpt_models_error
        } finally {
            activeAccount = plugin.openAiAccount.activeAccount()
            refreshingModels = false
        }
    }

    fun signIn(clientId: String?) {
        signingIn = true
        updateConnection(R.string.assistant_chatgpt_signin_error) {
            val result = withContext(Dispatchers.IO) {
                plugin.openAiAccount.signIn(clientId) { url ->
                    CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, Uri.parse(url))
                }
            }
            if (result != null) {
                accounts = plugin.openAiAccount.accounts()
                if (activeAccount?.clientId != result.clientId) model = ""
                activeAccount = result
                models = null
                signingIn = false
                loadChatGptModels()
            }
        }
    }

    val canConnect = if (useAccount) activeAccount?.canUsePlan == true else connected || key.isNotBlank()

    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
        topBar = {
            AapsTopAppBar(
                title = { Text(stringResource(R.string.assistant_plugin_name)) },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !busy) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.assistant_back))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(stringResource(R.string.assistant_provider))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistantProvider.entries.forEach { option ->
                    FilterChip(
                        selected = option == provider,
                        enabled = !busy,
                        onClick = { provider = option },
                        label = { Text(option.label) }
                    )
                }
            }
            if (provider == AssistantProvider.OPENAI) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !useAccount,
                        enabled = !busy,
                        onClick = { useAccount = false; error = null },
                        label = { Text(stringResource(R.string.assistant_key)) }
                    )
                    FilterChip(
                        selected = useAccount,
                        enabled = !busy,
                        onClick = { useAccount = true; error = null },
                        label = { Text(stringResource(R.string.assistant_chatgpt_account)) }
                    )
                }
            }
            if (useAccount) {
                val active = activeAccount
                if (active != null) {
                    Text(stringResource(R.string.assistant_chatgpt_active_account, active.label))
                    if (!active.canUsePlan) Text(stringResource(R.string.assistant_chatgpt_plan_unavailable))
                }
                if (accounts.size > 1 || (accounts.isNotEmpty() && active == null)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        accounts.forEach { account ->
                            FilterChip(
                                selected = account.clientId == active?.clientId,
                                enabled = !busy,
                                label = { Text(account.label) },
                                onClick = {
                                    updateConnection(R.string.assistant_chatgpt_signin_error) {
                                        withContext(Dispatchers.IO) { plugin.openAiAccount.select(account.clientId) }
                                        if (activeAccount?.clientId != account.clientId) model = ""
                                        activeAccount = account
                                        models = null
                                        if (account.hasSession) loadChatGptModels()
                                    }
                                }
                            )
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (signingIn) {
                        TextButton(onClick = { pendingJob?.cancel() }) { Text(stringResource(R.string.assistant_chatgpt_cancel)) }
                    } else {
                        Button(enabled = !busy, onClick = { signIn(active?.clientId) }) {
                            Text(stringResource(R.string.assistant_chatgpt_signin))
                        }
                        if (active != null) {
                            TextButton(enabled = !busy, onClick = { signIn(null) }) {
                                Text(stringResource(R.string.assistant_chatgpt_add_account))
                            }
                            if (active.hasSession) {
                                TextButton(
                                    enabled = !busy,
                                    onClick = {
                                        updateConnection(R.string.assistant_chatgpt_signout_error) {
                                            val confirmed = withContext(Dispatchers.IO) { plugin.openAiAccount.signOut() }
                                            accounts = plugin.openAiAccount.accounts()
                                            activeAccount = plugin.openAiAccount.activeAccount()
                                            models = null
                                            if (!confirmed) error = R.string.assistant_chatgpt_signout_error
                                        }
                                    }
                                ) { Text(stringResource(R.string.assistant_chatgpt_signout)) }
                            }
                        }
                    }
                }
            } else OutlinedTextField(
                value = key,
                onValueChange = {
                    key = it.take(2048)
                    models = null
                    error = null
                },
                label = { Text(stringResource(if (connected) R.string.assistant_replace_key else R.string.assistant_key)) },
                enabled = !busy,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation()
            )
            val refreshedModels = models
            val modelOptions = refreshedModels ?: listOfNotNull(model.takeIf(String::isNotBlank)?.let { AssistantModel(it) })
            val selectedModel = modelOptions.firstOrNull { it.id == model }
            ExposedDropdownMenuBox(
                expanded = modelMenuOpen,
                onExpandedChange = { modelMenuOpen = it },
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = selectedModel?.label ?: model,
                    onValueChange = {},
                    readOnly = true,
                    enabled = !busy,
                    singleLine = true,
                    label = { Text(stringResource(R.string.assistant_model)) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = modelMenuOpen) },
                    modifier = Modifier.fillMaxWidth()
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = !busy && modelOptions.isNotEmpty())
                )
                ExposedDropdownMenu(expanded = modelMenuOpen, onDismissRequest = { modelMenuOpen = false }) {
                    modelOptions.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(if (option.label == option.id) option.id else "${option.label} (${option.id})") },
                            onClick = {
                                model = option.id
                                modelMenuOpen = false
                            }
                        )
                    }
                }
            }
            ExposedDropdownMenuBox(
                expanded = reasoningMenuOpen,
                onExpandedChange = { if (!busy) reasoningMenuOpen = it }
            ) {
                OutlinedTextField(
                    value = stringResource(reasoning.label),
                    onValueChange = {},
                    readOnly = true,
                    enabled = !busy,
                    label = { Text(stringResource(R.string.assistant_reasoning)) },
                    supportingText = if (model.isNotBlank() && !reasoning.supportedBy(provider, model)) {
                        { Text(stringResource(R.string.assistant_reasoning_model_default)) }
                    } else null,
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = reasoningMenuOpen) },
                    modifier = Modifier.fillMaxWidth()
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = !busy)
                )
                ExposedDropdownMenu(expanded = reasoningMenuOpen, onDismissRequest = { reasoningMenuOpen = false }) {
                    AssistantReasoning.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(stringResource(option.label)) },
                            onClick = {
                                reasoning = option
                                reasoningMenuOpen = false
                            }
                        )
                    }
                }
            }
            TextButton(
                enabled = !busy && (if (useAccount) activeAccount?.hasSession == true else canConnect),
                onClick = {
                    val selectedProvider = provider
                    val draftKey = key.trim()
                    refreshingModels = true
                    if (useAccount) {
                        updateConnection(R.string.assistant_chatgpt_models_error) { loadChatGptModels() }
                    } else {
                        updateConnection(R.string.assistant_models_error) {
                            models = withContext(Dispatchers.IO) { plugin.refreshModels(selectedProvider, draftKey, useAccount = false) }
                        }
                    }
                }
            ) {
                Text(stringResource(if (refreshingModels) R.string.assistant_models_loading else R.string.assistant_models_refresh))
            }
            if (refreshedModels != null && refreshedModels.isEmpty()) {
                Text(stringResource(R.string.assistant_models_empty))
            } else if (refreshedModels != null && selectedModel == null) {
                Text(stringResource(R.string.assistant_model_unavailable))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !busy && validAssistantModelId(model) && canConnect &&
                        (refreshedModels == null || selectedModel != null),
                    onClick = {
                        val selectedProvider = provider
                        val selectedModel = model.trim()
                        val newKey = key.trim()
                        val useChatGptPlan = useAccount
                        updateConnection {
                            val selectedReasoning = reasoning
                            withContext(Dispatchers.IO) { plugin.saveConnection(selectedProvider, selectedModel, newKey, useChatGptPlan, selectedReasoning) }
                            key = ""
                            onBack()
                        }
                    }
                ) { Text(stringResource(R.string.assistant_save)) }
                if (!useAccount && connected) {
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            val selectedProvider = provider
                            updateConnection {
                                withContext(Dispatchers.IO) { plugin.disconnect(selectedProvider) }
                                connected = false
                                key = ""
                                models = null
                            }
                        }
                    ) { Text(stringResource(R.string.assistant_disconnect)) }
                }
            }
            error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            chatGptModelFailure?.let { failure ->
                val message = when {
                    failure.code == "plan_permission_missing" -> stringResource(R.string.assistant_chatgpt_plan_unavailable)
                    failure.code in setOf("subscription_sharing_user_not_eligible", "subscription_sharing_v2_user_not_eligible") ->
                        stringResource(R.string.assistant_chatgpt_not_eligible)
                    failure.code == "invalid_model_catalog" -> stringResource(R.string.assistant_chatgpt_models_response)
                    failure.code == "model_catalog_too_large" -> stringResource(R.string.assistant_chatgpt_models_too_large)
                    failure.status == 401 || (failure.status == 400 &&
                        failure.code in setOf("invalid_grant", "invalid_refresh_token", "refresh_token_expired")) ->
                        stringResource(R.string.assistant_chatgpt_login_again)
                    failure.status == 403 -> stringResource(R.string.assistant_chatgpt_models_forbidden)
                    failure.status == 429 -> stringResource(R.string.assistant_limit_error)
                    else -> stringResource(R.string.assistant_chatgpt_models_http_error, failure.status)
                }
                Text(message, color = MaterialTheme.colorScheme.error)
                failure.code?.takeUnless { it == "plan_permission_missing" }?.let {
                    Text(stringResource(R.string.assistant_chatgpt_error_code, it))
                }
                failure.requestId?.let { Text(stringResource(R.string.assistant_chatgpt_request_id, it)) }
            }
        }
    }
}

private val AssistantReasoning.label: Int
    get() = when (this) {
        AssistantReasoning.LOW -> R.string.assistant_reasoning_low
        AssistantReasoning.MEDIUM -> R.string.assistant_reasoning_medium
        AssistantReasoning.HIGH -> R.string.assistant_reasoning_high
    }
