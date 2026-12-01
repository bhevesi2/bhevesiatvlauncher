package hu.otthon.launcher

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.base.Secrets

/**
 * The kept secrets and the settings written from many threads at once: nothing written by one
 * may be lost by another (the NAS password once was, to the kids PIN rewritten meanwhile).
 */
@RunWith(RobolectricTestRunner::class)
class StoreTest {
    @Test
    fun secretsWrittenTogetherAllStay() {
        val ctx = RuntimeEnvironment.getApplication()
        Secrets.put(ctx, "nas_password", "kept")
        val start = CountDownLatch(1)
        val writers = (0 until 6).map { t ->
            thread {
                start.await()
                for (i in 0 until 40) Secrets.put(ctx, "k_${t}_$i", "v$i")
            }
        }
        // the kids PIN, written over and over as Home Assistant is asked
        val pin = thread {
            start.await()
            for (i in 0 until 200) Secrets.put(ctx, "kids_ha_pin", if (i % 2 == 0) "1234" else "4321")
        }
        start.countDown()
        writers.forEach { it.join() }
        pin.join()
        assertEquals("kept", Secrets.get(ctx, "nas_password"))
        for (t in 0 until 6) for (i in 0 until 40) assertEquals("k_${t}_$i", "v$i", Secrets.get(ctx, "k_${t}_$i"))
    }

    @Test
    fun settingsEditedTogetherAllStay() {
        val ctx = RuntimeEnvironment.getApplication()
        ConfigStore.edit(ctx) { it.put("nas", org.json.JSONObject().put("host", "nas").put("share", "Photos")) }
        val start = CountDownLatch(1)
        val writers = (0 until 6).map { t ->
            thread {
                start.await()
                for (i in 0 until 25) ConfigStore.edit(ctx) { it.put("e_${t}_$i", i) }
            }
        }
        start.countDown()
        writers.forEach { it.join() }
        val j = ConfigStore.read(ctx)
        assertEquals("nas", j.getJSONObject("nas").getString("host"))
        for (t in 0 until 6) for (i in 0 until 25) assertEquals(i, j.optInt("e_${t}_$i", -1))
    }
}
