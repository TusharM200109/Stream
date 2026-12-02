package com.example.widget

import android.content.Context
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.appwidget.updateAll
import com.example.PulseStreamApp
import com.example.data.local.WidgetLayoutMode
import com.example.data.local.WidgetThemeStyle

object WidgetKeys {
    val EXTRA_PLAY_TRACK_ID = ActionParameters.Key<String>("extra_play_track_id")
    val PREF_REVISION = intPreferencesKey("glance_widget_revision")
}

class CycleWidgetThemeAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val store = (context.applicationContext as PulseStreamApp).widgetPreferencesStore
        val current = store.getWidgetSettingsSnapshot().themeStyle
        val entries = WidgetThemeStyle.entries
        val next = entries[(entries.indexOf(current) + 1) % entries.size]
        store.updateWidgetCustomization(themeStyle = next)
        pushWidgetRevisionUpdate(context)
    }
}

class ToggleWidgetLayoutAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val store = (context.applicationContext as PulseStreamApp).widgetPreferencesStore
        val current = store.getWidgetSettingsSnapshot().layoutMode
        val next = if (current == WidgetLayoutMode.EXPANDED) {
            WidgetLayoutMode.COMPACT
        } else {
            WidgetLayoutMode.EXPANDED
        }
        store.updateWidgetCustomization(layoutMode = next)
        pushWidgetRevisionUpdate(context)
    }
}

suspend fun pushWidgetRevisionUpdate(context: Context) {
    val appContext = context.applicationContext
    val manager = GlanceAppWidgetManager(appContext)
    val glanceIds = manager.getGlanceIds(FavoritesWidget::class.java)
    val store = (appContext as PulseStreamApp).widgetPreferencesStore
    val snapshot = store.getWidgetSettingsSnapshot()
    for (glanceId in glanceIds) {
        updateAppWidgetState(appContext, glanceId) { prefs ->
            prefs[WidgetKeys.PREF_REVISION] = snapshot.revision
        }
    }
    FavoritesWidget().updateAll(appContext)
}
