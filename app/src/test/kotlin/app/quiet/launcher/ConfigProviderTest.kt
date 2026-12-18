package app.quiet.launcher

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowBinder

/** The config install.sh pushes (install.sh `push_config`). */
@RunWith(RobolectricTestRunner::class)
class ConfigProviderTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val uri = Uri.parse("content://app.quiet.launcher.config")
    private val provider = Robolectric.setupContentProvider(ConfigProvider::class.java, "app.quiet.launcher.config")

    @After fun reset() = ShadowBinder.reset()

    @Test fun storesKeyValueLines() {
        val kept = ConfigProvider.store(context, "HA_URL=http://192.168.1.2:8123\r\nHA_TOKEN=a.b-c=d\n\n#push 1\n")
        assertEquals(2, kept)
        assertEquals("http://192.168.1.2:8123", ConfigProvider.secret(context, "HA_URL"))
        assertEquals("a.b-c=d", ConfigProvider.secret(context, "HA_TOKEN"))
    }

    @Test fun ignoresAnythingElse() {
        assertEquals(0, ConfigProvider.store(context, "# comment\nha_url=x\nHA URL=x\nHA_EMPTY=\n=x\n#push 1"))
        assertEquals(setOf("#push"), context.getSharedPreferences("quiet_secrets", Context.MODE_PRIVATE).all.keys)
    }

    @Test fun eachPushReplacesTheWholeConfig() {
        ConfigProvider.store(context, "HA_URL=u\nHA_TOKEN=t\n#push 1")
        ConfigProvider.store(context, "HA_URL=v\n#push 2")
        assertEquals("v", ConfigProvider.secret(context, "HA_URL"))
        assertNull(ConfigProvider.secret(context, "HA_TOKEN"))
    }

    @Test fun aPushCutShortChangesNothing() {
        ConfigProvider.store(context, "HA_URL=u\nHA_TOKEN=t\n#push 1")
        assertEquals(-1, ConfigProvider.store(context, "HA_URL=v\nHA_TOK"))
        assertEquals(-1, ConfigProvider.store(context, ""))
        assertEquals("u", ConfigProvider.secret(context, "HA_URL"))
        assertEquals("t", ConfigProvider.secret(context, "HA_TOKEN"))
    }

    @Test fun listsKeysAndPushNeverValues() {
        ConfigProvider.store(context, "HA_URL=u\nHA_TOKEN=t\n#push 42")
        ShadowBinder.setCallingUid(2000)
        val info = provider.call("keys", null, null)!!
        assertEquals("HA_TOKEN HA_URL", info.getString("keys"))
        assertEquals("42", info.getString("push"))
        assertEquals(setOf("keys", "push"), info.keySet())
    }

    /** The security of the whole channel: no app on the TV may read or write it, only the ADB shell. */
    @Test fun onlyTheAdbShellGetsIn() {
        ShadowBinder.setCallingUid(Process.myUid() + 1)
        assertThrows(SecurityException::class.java) { provider.call("keys", null, null) }
        assertThrows(SecurityException::class.java) { provider.openFile(uri, "w") }
        val info = context.packageManager.resolveContentProvider("app.quiet.launcher.config", 0)!!
        assertEquals("android.permission.DUMP", info.readPermission)
        assertEquals("android.permission.DUMP", info.writePermission)
    }

    @Test fun shellWritesThroughAPipe() {
        ShadowBinder.setCallingUid(2000)
        val sink = provider.openFile(uri, "w")
        ParcelFileDescriptor.AutoCloseOutputStream(sink).use { it.write("HA_TOKEN=t0k\n#push 7\n".toByteArray()) }
        val deadline = System.currentTimeMillis() + 5000
        while (ConfigProvider.secret(context, "HA_TOKEN") == null && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals("t0k", ConfigProvider.secret(context, "HA_TOKEN"))
    }
}
