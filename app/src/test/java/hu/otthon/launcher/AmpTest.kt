package hu.otthon.launcher

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import android.os.PowerManager
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.tv.AmpRemote
import hu.otthon.launcher.tv.VolumeWatch
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/** The TV's own mute as it turns off, passed on to the amplifier or not. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [28, 34])
class AmpTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private var mutes = 0
    private var watch: VolumeWatch? = null

    private fun start(atOff: Boolean) {
        val cfg = Config.parse(JSONObject("""{"ha_url":"http://ha","ha_token":"t","amp_volume":{"remote":"remote.ir","mute_at_off":$atOff}}"""))
        watch = VolumeWatch(ctx, mute = { mutes++ }, steps = { _, _ -> }) { cfg }.also { it.start() }
        idle(0)
    }

    @After fun stop() { watch?.stop() }

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun screen(on: Boolean) {
        shadowOf(ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).setIsInteractive(on)
        ctx.sendBroadcast(Intent(if (on) Intent.ACTION_SCREEN_ON else Intent.ACTION_SCREEN_OFF))
        idle(0)
    }

    private fun tvMutes() {
        ctx.sendBroadcast(Intent(VolumeWatch.MUTE)
            .putExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", AudioManager.STREAM_MUSIC)
            .putExtra("android.media.EXTRA_STREAM_VOLUME_MUTED", true))
        idle(0)
    }

    @Test fun mutedWithTheTvAsBefore() {
        start(true)
        tvMutes()
        assertEquals(1, mutes)
        screen(false)
        assertEquals(1, mutes)
    }

    @Test fun notMutedWhenTheTvTurnsOff() {
        start(false)
        tvMutes()                 // the TV silences itself, then goes off
        idle(300)
        screen(false)
        tvMutes()                 // or only once it is off
        screen(true)
        idle(5000)                // and nothing is left over for the next start
        assertEquals(0, mutes)
    }

    @Test fun theMuteButtonStillWorks() {
        start(false)
        tvMutes()
        idle(VolumeWatch.OFF_WAIT_MS)
        assertEquals(1, mutes)
    }

    @Test fun theSettingIsRead() {
        assertTrue(AmpRemote.from(JSONObject("""{"remote":"remote.ir"}"""))!!.muteAtOff)
        assertFalse(AmpRemote.from(JSONObject("""{"remote":"remote.ir","mute_at_off":false}"""))!!.muteAtOff)
    }
}
