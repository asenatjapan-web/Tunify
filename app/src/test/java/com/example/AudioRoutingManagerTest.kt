package com.example

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import com.example.model.AudioDeviceType
import com.example.model.AudioOutputDevice
import com.example.util.AudioRoutingManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AudioRoutingManagerTest {

    @Test
    fun audioOutputDevice_shortLabel_formatsBilingualAndProductNames() {
        val btNamed = AudioOutputDevice(
            id = "bt_1",
            name = "Sony WH-1000XM5",
            type = AudioDeviceType.BLUETOOTH,
            rawProductName = "Sony WH-1000XM5"
        )
        assertEquals("Sony WH-1000XM5", btNamed.shortLabel(isArabic = false))
        assertEquals("Sony WH-1000XM5", btNamed.shortLabel(isArabic = true))

        val btGeneric = AudioOutputDevice(
            id = "bt_2",
            name = "Bluetooth Audio",
            type = AudioDeviceType.BLUETOOTH,
            rawProductName = null
        )
        assertEquals("Bluetooth Audio", btGeneric.shortLabel(isArabic = false))
        assertEquals("سماعة بلوتوث", btGeneric.shortLabel(isArabic = true))

        val wired = AudioOutputDevice(
            id = "wired_1",
            name = "Wired Headset",
            type = AudioDeviceType.WIRED_HEADSET
        )
        assertEquals("Wired Headset", wired.shortLabel(isArabic = false))
        assertEquals("سماعة سلكية", wired.shortLabel(isArabic = true))

        val speaker = AudioOutputDevice(
            id = "speaker",
            name = "Phone Speaker",
            type = AudioDeviceType.SPEAKER,
            rawProductName = "Speaker"
        )
        assertEquals("Phone Speaker", speaker.shortLabel(isArabic = false))
        assertEquals("سماعة الهاتف", speaker.shortLabel(isArabic = true))
    }

    @Test
    fun audioRoutingManager_enforcesMediaModeAndAutomaticDefaultRoute() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        @Suppress("DEPRECATION")
        audioManager.isSpeakerphoneOn = true

        val first = AudioRoutingManager.getInstance(context)
        val second = AudioRoutingManager.getInstance(context)
        assertSame(first, second)

        first.enforceMediaAudioRoutingMode()

        assertEquals(AudioManager.MODE_NORMAL, audioManager.mode)
        @Suppress("DEPRECATION")
        assertFalse(audioManager.isSpeakerphoneOn)
        assertNull(first.selectedDeviceInfo.value)

        // Selecting speaker when no external device is connected must keep route automatic (null)
        val speaker = AudioOutputDevice(
            id = "speaker",
            name = "Phone Speaker",
            type = AudioDeviceType.SPEAKER
        )
        assertTrue(first.selectAudioDevice(speaker))
        assertNull(first.selectedDeviceInfo.value)
    }

    @Test
    fun audioRoutingManager_becomingNoisy_notifiesDisconnectAndClearsRouteOverride() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = AudioRoutingManager.getInstance(context)
        val paused = AtomicBoolean(false)
        val listener: () -> Unit = { paused.set(true) }
        manager.addHeadphonesDisconnectedListener(listener)

        try {
            context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

            assertTrue(paused.get())
            assertNull(manager.selectedDeviceInfo.value)
        } finally {
            manager.removeHeadphonesDisconnectedListener(listener)
        }
    }
}
