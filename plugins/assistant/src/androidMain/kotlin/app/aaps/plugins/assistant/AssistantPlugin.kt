package app.aaps.plugins.assistant

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.protection.SecureEncrypt
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.BooleanComposedKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.ComposablePluginContent
import app.aaps.core.ui.compose.ComposeScreenContent
import app.aaps.core.ui.compose.ToolbarConfig
import app.aaps.core.ui.compose.navigation.LocalPluginNavigationRequest
import app.aaps.core.ui.compose.navigation.NavigationRequest
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Inject
@SingleIn(AppScope::class)
@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@IntKey(678)
class AssistantPlugin(
    context: Context,
    private val secureEncrypt: SecureEncrypt,
    private val constraintsChecker: ConstraintsChecker,
    private val preferences: Preferences,
    private val persistenceLayer: PersistenceLayer,
    private val activePlugin: () -> ActivePlugin,
    private val dateUtil: DateUtil,
    private val config: Config,
    aapsLogger: AAPSLogger,
    rh: ResourceHelper,
    notificationManager: NotificationManager
) : PluginBase(
    PluginDescription()
        .mainType(PluginType.SYNC)
        .pluginName(TextRef.AndroidRes(R.string.assistant_plugin_name))
        .icon(Icons.Default.AutoAwesome)
        .composeContent { it },
    aapsLogger, rh, notificationManager
), ComposablePluginContent {

    private val settings = context.getSharedPreferences("ai_assistant", Context.MODE_PRIVATE)
    private val api = MealAnalysisApi()
    private var searchMeal: SearchMeal? = null
    internal val openAiAccount = OpenAiAccountAuth(settings, secureEncrypt)

    init {
        // Config Builder stores enablement under the category and class name.
        val enablement = BooleanComposedKey.ConfigBuilderEnabled
        if (preferences.getIfExists(enablement, "SYNC_AssistantPlugin") == null) {
            preferences.getIfExists(enablement, "GENERAL_AssistantPlugin")?.let { previous ->
                preferences.put(enablement, "SYNC_AssistantPlugin", value = previous)
            }
        }
    }

    @Composable
    override fun Render(setToolbarConfig: (ToolbarConfig) -> Unit, onNavigateBack: () -> Unit, onSettings: (() -> Unit)?) {
        val title = stringResource(R.string.assistant_title)
        LaunchedEffect(title) {
            setToolbarConfig(ToolbarConfig(
                title = title,
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.assistant_back))
                    }
                },
                actions = {}
            ))
        }

        if (isEnabled()) {
            val navigate = LocalPluginNavigationRequest.current
            val initialMeal = remember { searchMeal }
            LaunchedEffect(initialMeal) { if (searchMeal === initialMeal) searchMeal = null }
            AssistantMealScreen(this, constraintsChecker.getMaxCarbsAllowed().value(), initialMeal) { carbs, type, extendedCarbs, notes ->
                navigate(NavigationRequest.BolusWizard(carbs, type, extendedCarbs, notes))
            }
        }
    }

    override fun getPreferenceScreenContent() = ComposeScreenContent { onBack ->
        AssistantConnectionScreen(plugin = this, onBack = onBack)
    }

    internal fun selectedProvider(): AssistantProvider =
        AssistantProvider.entries.firstOrNull { it.name == settings.getString("provider", null) } ?: AssistantProvider.GOOGLE

    internal fun usesOpenAiAccount(provider: AssistantProvider): Boolean =
        provider == AssistantProvider.OPENAI && settings.getBoolean("openai_use_chatgpt_account", false)

    internal fun model(provider: AssistantProvider, useAccount: Boolean = usesOpenAiAccount(provider)): String =
        if (useAccount) settings.getString("chatgpt_model", "").orEmpty()
        else settings.getString("model_${provider.name}", null) ?: provider.defaultModel

    internal fun hasConnection(provider: AssistantProvider): Boolean =
        if (usesOpenAiAccount(provider)) openAiAccount.activeAccount()?.canUsePlan == true
        else hasKey(provider)

    internal fun hasKey(provider: AssistantProvider): Boolean = settings.contains("key_${provider.name}")

    internal fun reasoning(provider: AssistantProvider): AssistantReasoning =
        AssistantReasoning.entries.firstOrNull { it.wireName == settings.getString("reasoning_${provider.name}", null) }
            ?: AssistantReasoning.MEDIUM

    internal fun saveConnection(
        provider: AssistantProvider, model: String, newKey: String, useAccount: Boolean, reasoning: AssistantReasoning
    ) {
        require(validAssistantModelId(model))
        val edit = settings.edit().putString("provider", provider.name).putString("reasoning_${provider.name}", reasoning.wireName)
        if (provider == AssistantProvider.OPENAI) edit.putBoolean("openai_use_chatgpt_account", useAccount)
        if (useAccount) {
            require(provider == AssistantProvider.OPENAI && openAiAccount.activeAccount()?.canUsePlan == true)
            check(edit.putString("chatgpt_model", model).commit())
            return
        }
        edit.putString("model_${provider.name}", model)
        if (newKey.isNotEmpty()) {
            require(newKey.length <= 2048 && newKey.all { it in '!'..'~' })
            val encrypted = secureEncrypt.encrypt(newKey, "AapsAiAssistant")
            check(encrypted.isNotEmpty())
            edit.putString("key_${provider.name}", encrypted)
        }
        check(edit.commit())
    }

    internal fun disconnect(provider: AssistantProvider) {
        check(settings.edit().remove("key_${provider.name}").commit())
    }

    internal suspend fun refreshModels(provider: AssistantProvider, draftKey: String, useAccount: Boolean): List<AssistantModel> {
        if (useAccount) {
            require(provider == AssistantProvider.OPENAI)
            return api.listChatGptModels(openAiAccount.accessToken())
        }
        val key = draftKey.ifEmpty { loadKey(provider) }
        if (key.isEmpty()) throw MealAnalysisFailure(401)
        require(key.length <= 2048 && key.all { it in '!'..'~' })
        return api.listModels(provider, key)
    }

    internal suspend fun analyze(
        provider: AssistantProvider, text: String, media: MealMedia?, history: List<MealTurn>, uiLanguageTag: String
    ): MealEstimate {
        check(isEnabled())
        val useAccount = usesOpenAiAccount(provider)
        val key = if (useAccount) openAiAccount.accessToken() else loadKey(provider)
        if (key.isEmpty()) throw MealAnalysisFailure(401)
        return api.estimate(provider, model(provider, useAccount), key, text, media, history, uiLanguageTag, useAccount, reasoning(provider))
    }

    @Composable
    fun RenderSearch(
        query: String,
        onQueryChange: (String) -> Unit,
        documentation: (String) -> String,
        onOpenMeal: () -> Unit,
        localResults: @Composable () -> Unit
    ) {
        AssistantSearch(query, onQueryChange, this, documentation, onMeal = { meal ->
            searchMeal = meal
            onOpenMeal()
        }, localResults = localResults)
    }

    internal suspend fun askFromSearch(
        provider: AssistantProvider, text: String, media: MealMedia?, history: List<MealTurn>, language: String, documentation: String
    ): MealEstimate {
        check(isEnabled() && selectedProvider() == provider)
        val useAccount = usesOpenAiAccount(provider)
        val key = if (useAccount) openAiAccount.accessToken() else loadKey(provider)
        if (key.isEmpty()) throw MealAnalysisFailure(401)
        return api.estimate(
            provider, model(provider, useAccount), key, text, media, history, language, useAccount, reasoning(provider),
            fromSearch = true, documentation = documentation, aapsVersion = config.VERSION_NAME
        )
    }

    @Composable
    fun RenderReview(onBack: () -> Unit) {
        AssistantReviewScreen(this, onBack)
    }

    internal suspend fun reviewSnapshot(days: Int, focus: String, includeLoopDetails: Boolean): String = withContext(Dispatchers.IO) {
        require(days in setOf(3, 7, 14))
        collectReviewData(persistenceLayer, preferences, activePlugin(), dateUtil.now(), days, focus, config.VERSION_NAME, includeLoopDetails)
    }

    internal suspend fun review(provider: AssistantProvider, input: String, language: String): AssistantReviewReply {
        check(isEnabled())
        val useAccount = usesOpenAiAccount(provider)
        val modelId = model(provider, useAccount)
        require(validAssistantModelId(modelId))
        check(selectedProvider() == provider && usesOpenAiAccount(provider) == useAccount && model(provider, useAccount) == modelId)
        val key = if (useAccount) openAiAccount.accessToken() else loadKey(provider)
        if (key.isEmpty()) throw MealAnalysisFailure(401)
        return api.review(provider, modelId, key, input, language, useAccount, reasoning(provider))
    }

    private fun loadKey(provider: AssistantProvider): String {
        val encrypted = settings.getString("key_${provider.name}", null).orEmpty()
        return if (encrypted.isEmpty()) "" else secureEncrypt.decrypt(encrypted)
    }
}
