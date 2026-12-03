package app.aaps.plugins.eversense.ui

import android.app.Application
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.resources.TextRefIdRegistry
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.interfaces.AppPlatform
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.CoreUiStringIds
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.LocalConfig
import app.aaps.core.ui.compose.LocalPreferences
import app.aaps.core.ui.compose.LocalSnackbarHostState
import app.aaps.core.ui.compose.navigation.LocalPluginNavigationRequest
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.core.ui.compose.preference.PluginPreferencesScreen
import app.aaps.plugins.eversense.EversensePlugin
import app.aaps.plugins.eversense.EversenseStringIds
import app.aaps.plugins.eversense.EversenseStrings
import app.aaps.plugins.eversense.R
import app.aaps.plugins.eversense.keys.EversenseBooleanKey
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.spy
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config as TestConfig
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@TestConfig(sdk = [35], application = Application::class, qualifiers = "en-rUS-w411dp-h540dp-xhdpi")
class EversenseSettingsTest {

    @get:Rule val compose = createComposeRule()

    @Before fun registerStrings() {
        TextRefIdRegistry.register("eversense") { name -> EversenseStringIds.idOf(name) }
        TextRefIdRegistry.register("coreUi") { name -> CoreUiStringIds.idOf(name) }
    }

    private fun show(enabled: Boolean, navigate: (NavigationRequest) -> Unit) {
        val preferences = mock<Preferences>()
        whenever(preferences.observe(StringKey.GeneralDarkMode)).thenReturn(MutableStateFlow("dark"))
        whenever(preferences.get(EversenseBooleanKey.EversenseCloudUploadEnabled)).thenReturn(true)
        val config = mock<Config>()
        whenever(config.platform).thenReturn(AppPlatform.Android)
        val texts = mock<TextResolver>()
        whenever(texts.gs(EversenseStrings.source_eversense)).thenReturn("Eversense")
        val plugin = spy(EversensePlugin(texts, mock(), preferences, config, mock(), { mock() }, mock(), mock(), mock(), mock(), { mock() }))
        doReturn(enabled).whenever(plugin).isEnabled()
        compose.setContent {
            CompositionLocalProvider(
                LocalPreferences provides preferences,
                LocalConfig provides config,
                LocalSnackbarHostState provides SnackbarHostState(),
                LocalPluginNavigationRequest provides navigate
            ) {
                AapsTheme { PluginPreferencesScreen(plugin, onBackClick = {}) }
            }
        }
        compose.onNodeWithText(label(R.string.eversense_cloud_upload_enabled)).assertIsDisplayed()
    }

    private fun label(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test fun activeSourceOpensSharedCalibrationFromSettings() {
        var request: NavigationRequest? = null
        show(enabled = true) { request = it }
        val action = compose.onNodeWithText(label(R.string.eversense_calibration_action)).assertIsDisplayed()
        action.performClick()
        compose.runOnIdle { assertEquals(NavigationRequest.Element(ElementType.CALIBRATION), request) }
    }

    @Test fun inactiveSourceDoesNotOfferCalibration() {
        show(enabled = false) { error("Unexpected navigation") }
        compose.onNodeWithText(label(R.string.eversense_calibration_action)).assertDoesNotExist()
    }
}
