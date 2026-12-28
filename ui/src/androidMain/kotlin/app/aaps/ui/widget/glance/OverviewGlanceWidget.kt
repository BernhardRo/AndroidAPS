package app.aaps.ui.widget.glance

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextDecoration
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.aaps.core.interfaces.configuration.awaitInitialized
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.DarkGeneralColors
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.loopColor
import app.aaps.core.ui.compose.navigation.DarkElementColors
import app.aaps.core.ui.compose.statusLevelToDescription
import app.aaps.ui.compose.overview.chips.tempTargetIconColor
import app.aaps.ui.compose.overview.chips.toIcon
import app.aaps.ui.compose.overview.statusLights.StatusItem
import app.aaps.ui.compose.overview.statusLights.StatusUiState

class OverviewGlanceWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val deps = WidgetDependencies.from(context)
        if (!deps.config.awaitInitialized(5_000L)) {
            provideContent {
                Box(
                    modifier = GlanceModifier.fillMaxSize().background(ColorProvider(Color.Black)),
                    contentAlignment = Alignment.Center
                ) {
                    OverviewText(deps.textResolver.gs(CoreUiStrings.loading), 14)
                }
            }
            return
        }
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val overview = deps.widgetStateLoader.loadState(appWidgetId)
        val devices = deps.overviewStatusLoader.loadSnapshot().state
        provideContent { OverviewContent(context, overview, devices, deps.textResolver) }
    }
}

@Composable
private fun OverviewContent(context: Context, overview: WidgetRenderState, devices: StatusUiState, textResolver: TextResolver) {
    val unavailable = textResolver.gs(CoreUiStrings.value_unavailable_short)
    val chips = overview.header.chips
    val sensitivity = listOfNotNull(
        overview.header.sensitivityText.takeIf(String::isNotBlank),
        overview.header.sensitivity.isfTo.takeIf(String::isNotBlank)
    ).joinToString(" · ").ifEmpty { unavailable }

    Column(
        modifier = GlanceModifier.fillMaxSize()
            .background(ColorProvider(Color(overview.backgroundColor)))
            .padding(8.dp)
    ) {
        GlucoseHeader(context, overview)
        Spacer(GlanceModifier.height(6.dp))

        Row(GlanceModifier.fillMaxWidth()) {
            OverviewMetric(GlanceModifier.defaultWeight(), overview.iobLabel, overview.iobText, DarkElementColors.insulin)
            OverviewMetric(GlanceModifier.defaultWeight(), overview.cobLabel, overview.cobText, DarkElementColors.cob)
            OverviewMetric(
                GlanceModifier.defaultWeight(),
                textResolver.gs(CoreUiStrings.target_label),
                chips.tempTargetText.ifBlank { unavailable },
                tempTargetIconColor(chips.tempTargetState, chips.tempTargetReason, DarkGeneralColors, neutral = Color.White)
            )
        }
        Spacer(GlanceModifier.height(4.dp))
        Row(GlanceModifier.fillMaxWidth()) {
            OverviewMetric(GlanceModifier.defaultWeight(), textResolver.gs(CoreUiStrings.profile), overview.profileText)
            OverviewMetric(GlanceModifier.defaultWeight(), textResolver.gs(CoreUiStrings.basalrate), overview.basalPercentText, DarkElementColors.tempBasal)
            OverviewMetric(GlanceModifier.defaultWeight(), textResolver.gs(CoreUiStrings.sensitivity), sensitivity, DarkElementColors.sensitivity)
        }

        val statusItems = listOfNotNull(devices.cannulaStatus, devices.insulinStatus, devices.sensorStatus, devices.batteryStatus)
        if (statusItems.isNotEmpty()) {
            Spacer(GlanceModifier.height(6.dp))
            Column(
                modifier = GlanceModifier.fillMaxWidth()
                    .cornerRadius(8.dp)
                    .background(ColorProvider(Color(WidgetChipNeutral)))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                statusItems.chunked(2).forEach { items ->
                    Row(GlanceModifier.fillMaxWidth()) {
                        items.forEach { DeviceStatus(it, textResolver, GlanceModifier.defaultWeight()) }
                        if (items.size == 1) Spacer(GlanceModifier.defaultWeight())
                    }
                }
            }
        }
    }
}

@Composable
private fun GlucoseHeader(context: Context, state: WidgetRenderState) {
    val modeColor = state.runningMode.loopColor(DarkGeneralColors)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(
            provider = ImageProvider(IconBitmapRenderer.render(context, state.runningMode.toIcon(), 16, modeColor)),
            contentDescription = null,
            modifier = GlanceModifier.size(16.dp)
        )
        OverviewText(state.runningModeSpoken, 13, modeColor, modifier = GlanceModifier.padding(start = 4.dp))
    }

    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val glucoseColor = if (state.strikeThrough) Color.LightGray else Color(state.bgColor)
        Text(
            text = state.bgText,
            modifier = GlanceModifier.semantics { contentDescription = "${state.bgSpoken} ${state.bgUnit}" },
            style = TextStyle(
                color = ColorProvider(glucoseColor),
                fontSize = 38.sp,
                fontWeight = FontWeight.Bold,
                textDecoration = if (state.strikeThrough) TextDecoration.LineThrough else TextDecoration.None
            ),
            maxLines = 1
        )
        if (!state.strikeThrough) state.arrowResId?.let { OverviewIcon(it, state.arrowDescription, glucoseColor, 23) }
        Column(GlanceModifier.padding(start = 6.dp)) {
            OverviewText(state.bgUnit, 11)
            if (!state.strikeThrough) OverviewText(state.deltaText, 13)
        }
        Spacer(GlanceModifier.defaultWeight())
        OverviewText(state.timeAgoText, 12, modifier = GlanceModifier.padding(start = 4.dp))
    }
}

@Composable
private fun OverviewMetric(modifier: GlanceModifier, label: String, value: String, accent: Color = Color.White) {
    Column(
        modifier = modifier.padding(horizontal = 2.dp)
            .cornerRadius(8.dp)
            .background(ColorProvider(Color(WidgetChipNeutral)))
            .padding(horizontal = 6.dp, vertical = 3.dp)
    ) {
        OverviewText(label, 10)
        OverviewText(value, 13, accent, FontWeight.Bold, maxLines = 2)
    }
}

@Composable
private fun DeviceStatus(item: StatusItem, textResolver: TextResolver, modifier: GlanceModifier) {
    Column(modifier.padding(vertical = 2.dp)) {
        OverviewText(item.label, 10)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (item.compactAge)
                StatusValue(item.age, item.ageStatus, textResolver, GlanceModifier)
            if (item.expandedLevel) item.level?.let { level ->
                StatusValue(level, item.levelStatus, textResolver, GlanceModifier.padding(start = if (item.compactAge) 5.dp else 0.dp))
            }
            if (!item.compactAge && (!item.expandedLevel || item.level == null))
                OverviewText(textResolver.gs(CoreUiStrings.value_unavailable_short), 12)
        }
    }
}

@Composable
private fun StatusValue(value: String, level: StatusLevel, textResolver: TextResolver, modifier: GlanceModifier) {
    val description = statusLevelToDescription(level)?.let { "$value, ${textResolver.gs(it)}" }
    val color = when (level) {
        StatusLevel.WARNING  -> DarkGeneralColors.statusWarning
        StatusLevel.CRITICAL -> DarkGeneralColors.statusCritical
        else                 -> Color.White
    }
    OverviewText(value, 12, color, FontWeight.Bold, modifier = modifier.let {
        if (description == null) it else it.semantics { contentDescription = description }
    })
}

@Composable
private fun OverviewIcon(resource: Int, description: String?, color: Color, size: Int) {
    Image(
        provider = ImageProvider(resource),
        contentDescription = description,
        modifier = GlanceModifier.size(size.dp),
        colorFilter = ColorFilter.tint(ColorProvider(color))
    )
}

@Composable
private fun OverviewText(
    text: String,
    size: Int,
    color: Color = Color(WidgetTextMuted),
    weight: FontWeight = FontWeight.Normal,
    maxLines: Int = 1,
    modifier: GlanceModifier = GlanceModifier
) {
    Text(text, modifier, style = TextStyle(color = ColorProvider(color), fontSize = size.sp, fontWeight = weight), maxLines = maxLines)
}
