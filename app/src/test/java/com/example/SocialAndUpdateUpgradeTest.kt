package com.example

import android.content.Context
import com.example.data.firebase.SharedPlaylistRepository
import com.example.data.firebase.SocialAndBroadcastRepository
import com.example.data.firebase.TunifyAdminConfig
import com.example.model.AppReleaseInfo
import com.example.model.BroadcastNotification
import com.example.model.LocalPushAlert
import com.example.model.ReleaseSource
import com.example.service.NotificationInboxStore
import com.example.service.TunifyMessagingService
import com.example.service.TunifyNotificationHelper
import com.example.update.AppUpdateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SocialAndUpdateUpgradeTest {

    @Test
    fun versionComparisonHandlesSemverAndBuildCodesAccurately() {
        assertTrue(AppUpdateManager.isNewerVersion("2.4.0", "2.5.0"))
        assertTrue(AppUpdateManager.isNewerVersion("2.4.0", "v2.10.0"))
        assertTrue(AppUpdateManager.isNewerVersion("2.4.0", "2.5.0-beta"))
        assertTrue(AppUpdateManager.isNewerVersion("2.4.0", "2.4.0", currentCode = 1, latestCode = 2))
        assertFalse(AppUpdateManager.isNewerVersion("2.4.0", "2.4.0", currentCode = 2, latestCode = 2))
        assertFalse(AppUpdateManager.isNewerVersion("2.5.0", "2.4.9"))
        assertFalse(AppUpdateManager.isNewerVersion("2.4.0", ""))
    }

    @Test
    fun githubSlugNormalizerAndReleaseJsonParserExtractApkAssetsSafely() {
        assertEquals("tunify-dev/tunify-app", AppUpdateManager.normalizeGitHubRepoSlug("https://github.com/tunify-dev/tunify-app"))
        assertEquals("tunify-dev/tunify-app", AppUpdateManager.normalizeGitHubRepoSlug("tunify-dev/tunify-app/"))
        assertEquals("", AppUpdateManager.normalizeGitHubRepoSlug("invalid"))

        val releaseJson = """
            {
              "tag_name": "v2.5.0",
              "name": "Tunify 2.5.0",
              "draft": false,
              "html_url": "https://github.com/tunify-dev/tunify-app/releases/tag/v2.5.0",
              "body": "- Added Friends live activity\n- Added System Updates",
              "assets": [
                {
                  "name": "tunify-universal-release.apk",
                  "browser_download_url": "https://github.com/tunify-dev/tunify-app/releases/download/v2.5.0/tunify.apk"
                }
              ]
            }
        """.trimIndent()

        val parsed = AppUpdateManager.parseGitHubReleaseJson(releaseJson)
        assertNotNull(parsed)
        assertEquals("2.5.0", parsed!!.latestVersion)
        assertTrue(parsed.apkDownloadUrl.endsWith("/tunify.apk"))
        assertEquals(ReleaseSource.GITHUB, parsed.source)

        val draftJson = """{"tag_name": "v3.0.0", "draft": true}"""
        assertNull(AppUpdateManager.parseGitHubReleaseJson(draftJson))
        assertNull(AppUpdateManager.parseGitHubReleaseJson("{broken"))
    }

    @Test
    fun mergeReleaseSourcesCombinesFirestoreAndGitHubMetadataAndRespectsInactiveFlag() {
        val fsRelease = AppReleaseInfo(
            latestVersion = "2.5.0",
            latestVersionCode = 5,
            changelogAr = "تحديث جديد مع ميزة الأصدقاء",
            apkDownloadUrl = "",
            storeUrl = "https://play.google.com/store/apps/details?id=com.example",
            isActive = true,
            forceUpdate = true,
            source = ReleaseSource.FIRESTORE
        )
        val ghRelease = AppReleaseInfo(
            latestVersion = "2.6.0",
            latestVersionCode = 0,
            changelogEn = "GitHub v2.6.0 performance fixes",
            apkDownloadUrl = "https://github.com/tunify/app/releases/download/v2.6.0/tunify.apk",
            githubRepo = "tunify/app",
            source = ReleaseSource.GITHUB
        )

        val merged = AppUpdateManager.mergeReleaseSources(fsRelease, ghRelease)
        assertNotNull(merged)
        assertEquals("2.6.0", merged!!.latestVersion)
        assertEquals(5, merged.latestVersionCode)
        assertEquals("تحديث جديد مع ميزة الأصدقاء", merged.changelogAr)
        assertTrue(merged.apkDownloadUrl.endsWith(".apk"))
        assertEquals("", merged.storeUrl)
        assertTrue(merged.forceUpdate)
        assertEquals(ReleaseSource.COMBINED, merged.source)

        // When Admin deactivates accidental release alert and no GitHub release exists, no update is surfaced
        val deactivated = fsRelease.copy(isActive = false)
        assertNull(AppUpdateManager.mergeReleaseSources(deactivated, null))
    }

    @Test
    fun notificationInboxStoreTracksReadStateDeduplicationAndFcmAlerts() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("tunify_notifications_inbox", Context.MODE_PRIVATE)
            .edit().clear().commit()

        val store = NotificationInboxStore(context)
        assertTrue(store.shouldNotifyUpdateVersion("2.5.0"))
        store.markUpdateVersionNotified("2.5.0")
        assertFalse(store.shouldNotifyUpdateVersion("2.5.0"))
        assertTrue(store.shouldNotifyUpdateVersion("2.6.0"))

        assertTrue(store.shouldNotifyBroadcast("bc_101"))
        store.markBroadcastNotified("bc_101")
        assertFalse(store.shouldNotifyBroadcast("bc_101"))

        store.markAsRead("bc_101")
        assertTrue(store.getReadIds().contains("bc_101"))

        store.addLocalPushAlert(
            LocalPushAlert(
                id = "fcm_55",
                title = "New Release",
                body = "Tunify v2.6.0 is live",
                priority = "update",
                versionTag = "2.6.0",
                receivedAtMs = 123456L
            )
        )
        val alerts = store.getLocalPushAlerts()
        assertEquals(1, alerts.size)
        assertEquals("fcm_55", alerts.first().id)
        assertEquals("update", alerts.first().priority)
    }

    @Test
    fun repositoryHelpersAndAdminAuthorizationEnforceStrictGuards() {
        val fallbackHandle = SocialAndBroadcastRepository.generateDefaultHandle("أحمد", "ahmed@mail.com", "ab1234xyz")
        assertTrue(fallbackHandle.startsWith("ahmed_ab12"))
        val handle = SocialAndBroadcastRepository.generateDefaultHandle("Asenat", "asenatjapan@gmail.com", "uid9988xyz")
        assertTrue(handle.startsWith("asenatjapan_"))

        assertEquals("music_fan99", SocialAndBroadcastRepository.normalizeHandle("  @Music_Fan99!! "))
        assertTrue(SocialAndBroadcastRepository.generateInviteCode("AbC123999").startsWith("TUN-ABC123"))
        assertEquals(
            SocialAndBroadcastRepository.canonicalFriendshipId("uidB", "uidA"),
            SocialAndBroadcastRepository.canonicalFriendshipId("uidA", "uidB")
        )

        assertTrue(TunifyAdminConfig.isAuthorizedAdmin("malekgamingyhflow123456789@gmail.com", hasAdminMarkerDoc = false))
        assertTrue(TunifyAdminConfig.isAuthorizedAdmin("  MalekGamingYhFlow123456789@GMAIL.COM ", hasAdminMarkerDoc = false))
        assertFalse(TunifyAdminConfig.isAuthorizedAdmin("asenatjapan@gmail.com", hasAdminMarkerDoc = false))
        assertTrue(TunifyAdminConfig.isAuthorizedAdmin("other@gmail.com", hasAdminMarkerDoc = true))
        assertTrue(TunifyAdminConfig.isAuthorizedAdmin("other@gmail.com", userRole = "admin"))
        assertTrue(TunifyAdminConfig.isAuthorizedAdmin("other@gmail.com", userRole = "  ADMIN "))
        assertFalse(TunifyAdminConfig.isAuthorizedAdmin("someone@gmail.com", uid = "random_uid", hasAdminMarkerDoc = false, userRole = "user"))
        assertFalse(TunifyAdminConfig.isAuthorizedAdmin(null, uid = null, hasAdminMarkerDoc = false, userRole = null))
    }

    @Test
    fun broadcastNotificationAndFcmPayloadResolveMessageWithSafeFallbacks() {
        val primary = BroadcastNotification(
            id = "b1",
            title = "Update Available",
            message = "Version 3.0 includes shared playlists!",
            body = "Fallback body"
        )
        assertEquals("Version 3.0 includes shared playlists!", primary.resolvedBody())

        val fallbackBody = BroadcastNotification(id = "b2", title = "Alert", body = "Body text")
        assertEquals("Body text", fallbackBody.resolvedBody())

        val fallbackText = BroadcastNotification(id = "b3", title = "Alert", text = "Text field")
        assertEquals("Text field", fallbackText.resolvedBody())

        val fallbackContent = BroadcastNotification(id = "b4", title = "Alert", content = "Content field")
        assertEquals("Content field", fallbackContent.resolvedBody())

        val fallbackDesc = BroadcastNotification(id = "b5", title = "Alert", description = "Description field")
        assertEquals("Description field", fallbackDesc.resolvedBody())

        assertEquals(
            "Full broadcast message",
            TunifyMessagingService.extractBroadcastBody(null, mapOf("message" to "Full broadcast message", "body" to "Other"))
        )
        assertEquals(
            "Fallback content",
            TunifyMessagingService.extractBroadcastBody(null, mapOf("content" to "Fallback content"))
        )
        assertEquals("Tunify Alert", TunifyMessagingService.extractBroadcastTitle(null, mapOf("title" to "Tunify Alert")))
        assertTrue(TunifyMessagingService.isBroadcastPayloadActive(mapOf("active" to "true")))
        assertFalse(TunifyMessagingService.isBroadcastPayloadActive(mapOf("active" to "false")))
    }

    @Test
    fun sharedPlaylistCodeHelpersNormalizeAndGenerateValidShortCodes() {
        val generated = SharedPlaylistRepository.generateShortPlaylistCode("abc987seed")
        assertTrue(generated.startsWith("TUNIFY-"))
        assertEquals(11, generated.length)

        assertEquals("TUNIFY-ABCD", SharedPlaylistRepository.normalizePlaylistCode("  tunify-abcd "))
        assertEquals("TUNIFY-77KQ", SharedPlaylistRepository.normalizePlaylistCode("77kq"))
        assertEquals("TUNIFY-92LM", SharedPlaylistRepository.normalizePlaylistCode("TUN-92LM"))
        assertEquals("", SharedPlaylistRepository.normalizePlaylistCode("   "))
    }

    @Test
    fun notificationHelperPostsUpdateAndBroadcastNotificationsSafely() {
        val context = RuntimeEnvironment.getApplication()
        TunifyNotificationHelper.ensureChannels(context)
        TunifyNotificationHelper.showUpdateNotification(
            context = context,
            version = "2.5.0",
            changelog = "Improved audio FX",
            isArabic = true
        )
        TunifyNotificationHelper.showBroadcastNotification(
            context = context,
            broadcastId = "bc_test",
            title = "Tunify Alert",
            body = "Welcome to Tunify!",
            isImportant = true
        )
    }
}
