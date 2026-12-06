package com.example

import android.graphics.Bitmap
import android.graphics.Color
import androidx.room.Room
import com.example.data.db.AppDatabase
import com.example.data.db.FollowedArtistEntity
import com.example.data.repository.MusicRepository
import com.example.model.Song
import com.example.ui.theme.TunifyAppTheme
import com.example.util.ArtistImageResolver
import com.example.widget.TunifyMusicWidgetProvider
import com.example.widget.TunifyWidgetShape
import com.example.widget.WidgetStateBridge
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WidgetAndFollowUpgradeTest {

    @Test
    fun widgetStateBridgeDefaultsToRoyalVioletAndPersistsThemeSwitches() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("tunify_widget_state", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences("user_profile_prefs", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()

        assertEquals(TunifyAppTheme.ROYAL_VIOLET, WidgetStateBridge.loadTheme(context))

        WidgetStateBridge.saveTheme(context, TunifyAppTheme.SPOTIFY_OBSIDIAN)
        assertEquals(TunifyAppTheme.SPOTIFY_OBSIDIAN, WidgetStateBridge.loadTheme(context))

        WidgetStateBridge.saveTheme(context, TunifyAppTheme.MIDNIGHT_CYAN)
        assertEquals(TunifyAppTheme.MIDNIGHT_CYAN, WidgetStateBridge.loadTheme(context))
    }

    @Test
    fun widgetThemeStyleProducesDistinctColorsPerThemeAndBuildsAllThreeWidgetShapes() {
        val context = RuntimeEnvironment.getApplication()
        val violetStyle = TunifyMusicWidgetProvider.resolveWidgetThemeStyle(TunifyAppTheme.ROYAL_VIOLET)
        val obsidianStyle = TunifyMusicWidgetProvider.resolveWidgetThemeStyle(TunifyAppTheme.SPOTIFY_OBSIDIAN)
        val cyanStyle = TunifyMusicWidgetProvider.resolveWidgetThemeStyle(TunifyAppTheme.MIDNIGHT_CYAN)

        assertNotEquals(violetStyle.accentColor, obsidianStyle.accentColor)
        assertNotEquals(obsidianStyle.accentColor, cyanStyle.accentColor)
        assertNotEquals(violetStyle.gradientStart, cyanStyle.gradientStart)

        val tintedViolet = TunifyMusicWidgetProvider.resolveWidgetThemeStyle(
            appTheme = TunifyAppTheme.ROYAL_VIOLET,
            coverTint = Color.rgb(235, 80, 90)
        )
        assertNotEquals(violetStyle.gradientStart, tintedViolet.gradientStart)

        val sampleSong = Song(
            id = 42L,
            title = "Tamally Maak",
            artist = "عمرو دياب",
            album = "Tamally Maak",
            durationMs = 240_000L,
            localUri = "/music/tamally.mp3"
        )
        val sampleBmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(120, 40, 190))
        }

        val expectedLayouts = mapOf(
            TunifyWidgetShape.COMPACT_PILL to R.layout.widget_music_compact,
            TunifyWidgetShape.CLASSIC_CARD to R.layout.widget_music_player,
            TunifyWidgetShape.SHOWCASE_POSTER to R.layout.widget_music_poster
        )

        expectedLayouts.forEach { (shape, layoutId) ->
            val viewsPopulated = TunifyMusicWidgetProvider.buildPopulatedRemoteViews(
                context = context,
                song = sampleSong,
                isPlaying = true,
                isArabic = true,
                albumBitmap = sampleBmp,
                shape = shape,
                appTheme = TunifyAppTheme.ROYAL_VIOLET
            )
            assertNotNull(viewsPopulated)
            assertEquals(layoutId, viewsPopulated.layoutId)

            val viewsEmpty = TunifyMusicWidgetProvider.buildPopulatedRemoteViews(
                context = context,
                song = null,
                isPlaying = false,
                isArabic = false,
                albumBitmap = null,
                shape = shape,
                appTheme = TunifyAppTheme.MIDNIGHT_CYAN
            )
            assertNotNull(viewsEmpty)
            assertEquals(layoutId, viewsEmpty.layoutId)
        }
    }

    @Test
    fun artistImageResolverNormalizesYouTubeAvatarsAndRejectsStockPlaceholders() {
        assertEquals(
            "https://yt3.googleusercontent.com/ytc/avatar=s400-c-k-c0x00ffffff-no-rj",
            ArtistImageResolver.normalizeAvatarUrl("//yt3.googleusercontent.com/ytc/avatar=s68-c-k-c0x00ffffff-no-rj")
        )
        assertEquals(
            "https://yt3.ggpht.com/test=s400-c-k",
            ArtistImageResolver.normalizeAvatarUrl("http://yt3.ggpht.com/test=s88-c-k")
        )
        assertEquals(
            "",
            ArtistImageResolver.normalizeAvatarUrl("https://images.unsplash.com/photo-12345")
        )
        assertTrue(
            ArtistImageResolver.isYouTubeAvatarUrl("https://yt3.googleusercontent.com/ytc/sample=s400-c")
        )
        assertFalse(
            ArtistImageResolver.isYouTubeAvatarUrl("https://upload.wikimedia.org/sample.jpg")
        )
    }

    @Test
    fun repositoryDeduplicatesAndRestoresCloudFollowedArtistsWithNormalizedAvatar() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = MusicRepository(db)

            // Cloud restore for English & Arabic variants should merge into single canonical entry
            repo.upsertFollowedArtistFromCloud(
                artistName = "Amr Diab",
                avatarUrl = "//yt3.googleusercontent.com/ytc/amr=s68-c-k",
                genre = "Arabic Pop",
                userId = "uid_123",
                followedAt = 1_000L
            )
            repo.upsertFollowedArtistFromCloud(
                artistName = "عمرو دياب",
                avatarUrl = "",
                genre = "Arabic Pop",
                userId = "uid_123",
                followedAt = 2_000L
            )

            val listAfterCloud = repo.followedArtists.first()
            assertEquals(1, listAfterCloud.size)
            assertEquals(
                "https://yt3.googleusercontent.com/ytc/amr=s400-c-k",
                listAfterCloud.first().avatarUrl
            )

            // Inserting a duplicate un-normalized artist row and running deduplication merges cleanly
            db.followedArtistDao().insertArtist(
                FollowedArtistEntity(
                    artistName = "tamer hosny - official",
                    avatarUrl = "",
                    genre = "Pop",
                    userId = "uid_123"
                )
            )
            repo.normalizeAndDeduplicateFollowedArtists()
            val afterNorm = repo.followedArtists.first()
            assertTrue(afterNorm.any { it.avatarUrl.contains("yt3.googleusercontent.com") })
        } finally {
            db.close()
        }
    }
}
