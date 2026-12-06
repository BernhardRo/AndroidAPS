package app.aaps.plugins.assistant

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.aaps.core.ui.compose.AapsTopAppBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun AssistantConnectionScreen(plugin: AssistantPlugin, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var provider by remember(plugin) { mutableStateOf(plugin.selectedProvider()) }
    var model by remember(plugin, provider) { mutableStateOf(plugin.model(provider)) }
    var models by remember(provider) { mutableStateOf<List<AssistantModel>?>(null) }
    var modelMenuOpen by remember(provider) { mutableStateOf(false) }
    var key by remember(provider) { mutableStateOf("") }
    var connected by remember(plugin, provider) { mutableStateOf(plugin.hasKey(provider)) }
    var busy by remember { mutableStateOf(false) }
    var error by remember(provider) { mutableStateOf<Int?>(null) }
    var refreshingModels by remember { mutableStateOf(false) }

    fun updateConnection(errorMessage: Int = R.string.assistant_settings_error, action: suspend () -> Unit) {
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = errorMessage
            } finally {
                refreshingModels = false
                busy = false
            }
        }
    }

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
            OutlinedTextField(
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
            val modelOptions = refreshedModels ?: listOf(AssistantModel(model))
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
            TextButton(
                enabled = !busy && (connected || key.isNotBlank()),
                onClick = {
                    val selectedProvider = provider
                    val draftKey = key.trim()
                    refreshingModels = true
                    updateConnection(R.string.assistant_models_error) {
                        models = withContext(Dispatchers.IO) { plugin.refreshModels(selectedProvider, draftKey) }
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
                    enabled = !busy && validAssistantModelId(model) && (connected || key.isNotBlank()) &&
                        (refreshedModels == null || selectedModel != null),
                    onClick = {
                        val selectedProvider = provider
                        val selectedModel = model.trim()
                        val newKey = key.trim()
                        updateConnection {
                            withContext(Dispatchers.IO) { plugin.saveConnection(selectedProvider, selectedModel, newKey) }
                            key = ""
                            onBack()
                        }
                    }
                ) { Text(stringResource(R.string.assistant_save)) }
                if (connected) {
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
        }
    }
}
