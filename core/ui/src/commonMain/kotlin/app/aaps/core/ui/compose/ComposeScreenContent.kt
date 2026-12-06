package app.aaps.core.ui.compose

import androidx.compose.runtime.Composable
import app.aaps.core.keys.interfaces.PreferenceItem

/**
 * Interface for providing Compose screen content to the preference system.
 * Plugins can expose this as their entire preferences screen or as an intent preference's destination.
 *
 * Defined in core:ui (which has Compose dependencies) so the @Composable
 * annotation works correctly. Stored as Any? in core:keys which has no
 * Compose dependency.
 */
fun interface ComposeScreenContent : PreferenceItem {

    @Composable
    fun Content(onBack: () -> Unit)
}
