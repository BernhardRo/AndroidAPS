package app.aaps.ui.widget

import androidx.glance.appwidget.GlanceAppWidgetReceiver
import app.aaps.ui.widget.glance.OverviewGlanceWidget

class OverviewWidget : GlanceAppWidgetReceiver() {

    override val glanceAppWidget = OverviewGlanceWidget()
}
