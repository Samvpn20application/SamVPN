package dev.cluvex.zedsecure.desktop

import dev.cluvex.zedsecure.desktop.core.SystemProxy
import dev.cluvex.zedsecure.desktop.core.isOrphanEngine
import java.io.File
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LeftoversTest {
    private val work = File(System.getProperty("java.io.tmpdir"), "zedsecure").absoluteFile
    private val now = Instant.now()

    @Test
    fun enginesFromAnEarlierRunAreOrphans() {
        assertTrue(isOrphanEngine(File(work, "xray.exe"), work, now.minusSeconds(600), now))
        assertTrue(isOrphanEngine(File(work, "tor/tor.exe"), work, now.minusSeconds(600), now))
    }

    @Test
    fun enginesOfThisRunAndOtherProgramsAreLeftAlone() {
        assertFalse(isOrphanEngine(File(work, "xray.exe"), work, now.plusSeconds(5), now), "started by this run")
        assertFalse(isOrphanEngine(File("/usr/bin/xray"), work, now.minusSeconds(600), now), "not ours")
        assertFalse(isOrphanEngine(File(work.parentFile, "zedsecure-other/xray"), work, now.minusSeconds(600), now))
        assertFalse(isOrphanEngine(File(work, "xray.exe"), work, null, now), "start time unknown")
    }

    @Test
    fun readsTheWindowsProxySettings() {
        val out = """

            HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Internet Settings
                ProxyEnable    REG_DWORD    0x1
                ProxyServer    REG_SZ    127.0.0.1:10808
                ProxyOverride    REG_SZ    localhost;127.*;<local>
        """.trimIndent()
        assertEquals(true to "127.0.0.1:10808", SystemProxy.parseRegQuery(out))
        assertEquals(false to null, SystemProxy.parseRegQuery("    ProxyEnable    REG_DWORD    0x0"))
    }

    @Test
    fun onlyAProxyStillPointingAtSamVpnIsTurnedOff() {
        assertTrue(SystemProxy.leftBehind("127.0.0.1:10808", true, "127.0.0.1:10808"))
        assertTrue(SystemProxy.leftBehind("127.0.0.1:10808", true, "http=127.0.0.1:10808;https=127.0.0.1:10808"))
        assertFalse(SystemProxy.leftBehind("127.0.0.1:10808", false, "127.0.0.1:10808"), "already off")
        assertFalse(SystemProxy.leftBehind("127.0.0.1:10808", true, "proxy.corp:8080"), "the user's own proxy")
    }
}
