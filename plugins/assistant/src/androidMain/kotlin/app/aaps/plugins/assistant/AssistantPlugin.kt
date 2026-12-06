package app.aaps.plugins.assistant

import android.content.Context
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.protection.SecureEncrypt
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.BooleanComposedKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.ComposeScreenContent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding

@Inject
@SingleIn(AppScope::class)
@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@IntKey(678)
class AssistantPlugin(
    context: Context,
    private val secureEncrypt: SecureEncrypt,
    preferences: Preferences,
    aapsLogger: AAPSLogger,
    rh: ResourceHelper,
    notificationManager: NotificationManager
) : PluginBase(
    PluginDescription()
        .mainType(PluginType.SYNC)
        .pluginName(TextRef.AndroidRes(R.string.assistant_plugin_name)),
    aapsLogger, rh, notificationManager
) {

    private val settings = context.getSharedPreferences("ai_assistant", Context.MODE_PRIVATE)
    private val api = MealAnalysisApi()

    init {
        // Config Builder stores enablement under the category and class name.
        val enablement = BooleanComposedKey.ConfigBuilderEnabled
        if (preferences.getIfExists(enablement, "SYNC_AssistantPlugin") == null) {
            preferences.getIfExists(enablement, "GENERAL_AssistantPlugin")?.let { previous ->
                preferences.put(enablement, "SYNC_AssistantPlugin", value = previous)
            }
        }
    }

    override fun getPreferenceScreenContent() = ComposeScreenContent { onBack ->
        AssistantConnectionScreen(plugin = this, onBack = onBack)
    }

    internal fun selectedProvider(): AssistantProvider =
        AssistantProvider.entries.firstOrNull { it.name == settings.getString("provider", null) } ?: AssistantProvider.GOOGLE

    internal fun model(provider: AssistantProvider): String =
        settings.getString("model_${provider.name}", null) ?: provider.defaultModel

    internal fun hasKey(provider: AssistantProvider): Boolean = settings.contains("key_${provider.name}")

    internal fun saveConnection(provider: AssistantProvider, model: String, newKey: String) {
        require(validAssistantModelId(model))
        val edit = settings.edit().putString("provider", provider.name).putString("model_${provider.name}", model)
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

    internal suspend fun refreshModels(provider: AssistantProvider, draftKey: String): List<AssistantModel> {
        val key = draftKey.ifEmpty { loadKey(provider) }
        if (key.isEmpty()) throw MealAnalysisFailure(401)
        require(key.length <= 2048 && key.all { it in '!'..'~' })
        return api.listModels(provider, key)
    }

    internal suspend fun analyze(
        provider: AssistantProvider, text: String, media: MealMedia?, history: List<MealTurn>, language: String
    ): MealEstimate {
        check(isEnabled())
        val key = loadKey(provider)
        if (key.isEmpty()) throw MealAnalysisFailure(401)
        return api.estimate(provider, model(provider), key, text, media, history, language)
    }

    private fun loadKey(provider: AssistantProvider): String {
        val encrypted = settings.getString("key_${provider.name}", null).orEmpty()
        return if (encrypted.isEmpty()) "" else secureEncrypt.decrypt(encrypted)
    }
}
