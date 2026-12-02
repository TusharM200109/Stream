package com.example.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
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
import androidx.glance.layout.width
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.example.MainActivity
import com.example.PulseStreamApp
import com.example.R
import com.example.data.local.WidgetFavoriteItem
import com.example.data.local.WidgetLayoutMode
import com.example.data.local.WidgetSettings
import com.example.data.local.WidgetThemeStyle
import com.example.data.remote.YouTubeRepository

class FavoritesWidget : GlanceAppWidget() {

    override val stateDefinition = PreferencesGlanceStateDefinition
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val store = (context.applicationContext as PulseStreamApp).widgetPreferencesStore
        val initialSettings = store.getWidgetSettingsSnapshot()

        provideContent {
            // Observe Preferences state changes to re-trigger content on revision updates
            val prefs = currentState<Preferences>()
            val _revision = prefs[WidgetKeys.PREF_REVISION] ?: initialSettings.revision
            val settings = initialSettings
            val displayItems = settings.favorites.ifEmpty {
                YouTubeRepository.builtInCatalog.take(3).map {
                    WidgetFavoriteItem(
                        id = it.id,
                        title = it.title,
                        artist = it.artist,
                        hasVideo = it.hasVideo
                    )
                }
            }
            WidgetContent(settings = settings, favorites = displayItems)
        }
    }

    @Composable
    private fun WidgetContent(
        settings: WidgetSettings,
        favorites: List<WidgetFavoriteItem>
    ) {
        val (bgColor, cardColor, primaryText, secondaryText, accentColor) = when (settings.themeStyle) {
            WidgetThemeStyle.OBSIDIAN -> WidgetPalette(
                bg = Color(0xFF0E0E12),
                card = Color(0xFF1D1D24),
                primaryText = Color(0xFFFFFFFF),
                secondaryText = Color(0xFFA8A8B3),
                accent = Color(0xFFFF0033)
            )
            WidgetThemeStyle.CRIMSON -> WidgetPalette(
                bg = Color(0xFF28060E),
                card = Color(0xFF420E1A),
                primaryText = Color(0xFFFFFFFF),
                secondaryText = Color(0xFFFFC8D2),
                accent = Color(0xFFFF4066)
            )
            WidgetThemeStyle.GLASS_LIGHT -> WidgetPalette(
                bg = Color(0xFFF6F6FA),
                card = Color(0xFFFFFFFF),
                primaryText = Color(0xFF111116),
                secondaryText = Color(0xFF5D5D69),
                accent = Color(0xFFD9002B)
            )
        }

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(ColorProvider(bgColor))
                .cornerRadius(20.dp)
                .padding(12.dp)
        ) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    provider = ImageProvider(R.mipmap.ic_launcher_round),
                    contentDescription = "PulseStream",
                    modifier = GlanceModifier.size(24.dp)
                )
                Spacer(modifier = GlanceModifier.width(8.dp))
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = "PulseStream",
                        style = TextStyle(
                            color = ColorProvider(primaryText),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1
                    )
                    Text(
                        text = if (settings.favorites.isEmpty()) "Quick Picks" else "Synced Favorites",
                        style = TextStyle(
                            color = ColorProvider(secondaryText),
                            fontSize = 11.sp
                        ),
                        maxLines = 1
                    )
                }

                // Quick theme cycler button
                Box(
                    modifier = GlanceModifier
                        .background(ColorProvider(cardColor))
                        .cornerRadius(12.dp)
                        .clickable(actionRunCallback<CycleWidgetThemeAction>())
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "Theme",
                        style = TextStyle(
                            color = ColorProvider(accentColor),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                }
                Spacer(modifier = GlanceModifier.width(6.dp))
                Box(
                    modifier = GlanceModifier
                        .background(ColorProvider(cardColor))
                        .cornerRadius(12.dp)
                        .clickable(actionRunCallback<ToggleWidgetLayoutAction>())
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (settings.layoutMode == WidgetLayoutMode.COMPACT) "List" else "Mini",
                        style = TextStyle(
                            color = ColorProvider(primaryText),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                }
            }

            Spacer(modifier = GlanceModifier.height(10.dp))

            val maxItems = if (settings.layoutMode == WidgetLayoutMode.COMPACT) 1 else 3
            val visibleItems = favorites.take(maxItems)

            visibleItems.forEachIndexed { index, item ->
                Row(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .background(ColorProvider(cardColor))
                        .cornerRadius(12.dp)
                        .clickable(
                            actionStartActivity<MainActivity>(
                                actionParametersOf(WidgetKeys.EXTRA_PLAY_TRACK_ID to item.id)
                            )
                        )
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = GlanceModifier
                            .size(28.dp)
                            .background(ColorProvider(accentColor))
                            .cornerRadius(14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "▶",
                            style = TextStyle(
                                color = ColorProvider(Color.White),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                    Spacer(modifier = GlanceModifier.width(10.dp))
                    Column(modifier = GlanceModifier.defaultWeight()) {
                        Text(
                            text = item.title,
                            style = TextStyle(
                                color = ColorProvider(primaryText),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            maxLines = 1
                        )
                        Text(
                            text = item.artist,
                            style = TextStyle(
                                color = ColorProvider(secondaryText),
                                fontSize = 11.sp
                            ),
                            maxLines = 1
                        )
                    }
                    if (settings.showVideoBadge && item.hasVideo) {
                        Box(
                            modifier = GlanceModifier
                                .background(ColorProvider(bgColor))
                                .cornerRadius(6.dp)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "VIDEO",
                                style = TextStyle(
                                    color = ColorProvider(accentColor),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                    }
                }
                if (index < visibleItems.lastIndex) {
                    Spacer(modifier = GlanceModifier.height(6.dp))
                }
            }
        }
    }

    private data class WidgetPalette(
        val bg: Color,
        val card: Color,
        val primaryText: Color,
        val secondaryText: Color,
        val accent: Color
    )
}
