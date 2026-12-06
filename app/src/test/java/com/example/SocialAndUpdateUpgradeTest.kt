package com.example

import android.content.Context
import com.example.data.firebase.SocialAndBroadcastRepository
import com.example.data.firebase.TunifyAdminConfig
import com.example.model.AppReleaseInfo
import com.example.model.LocalPushAlert
import com.example.model.ReleaseSource
import com.example.service.NotificationInboxStore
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
    fun mergeReleaseSourcesCombinesFirestoreAndGitHubMetadata() {
        val fsRelease = AppReleaseInfo(
            latestVersion = "2.5.0",
            latestVersionCode = 5,
            changelogAr = "تحديث جديد مع ميزة الأصدقاء",
            apkDownloadUrl = "",
            storeUrl = "https://play.google.com/store/apps/details?id=com.example",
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
        assertTrue(merged.forceUpdate)
        assertEquals(ReleaseSource.COMBINED, merged.source)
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

        assertTrue(TunifyAdminConfig.isAuthorizedAdmin("asenatjapan@gmail.com", hasAdminMarkerDoc = false))
        assertTrue(TunifyAdminConfig.isAuthorizedAdmin("  ASENATJAPAN@GMAIL.COM ", hasAdminMarkerDoc = false))
        assertTrue(TunifyAdminConfig.isAuthorizedAdmin("other@gmail.com", hasAdminMarkerDoc = true))
        assertFalse(TunifyAdminConfig.isAuthorizedAdmin("someone@gmail.com", hasAdminMarkerDoc = false))
        assertFalse(TunifyAdminConfig.isAuthorizedAdmin(null, hasAdminMarkerDoc = false))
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
