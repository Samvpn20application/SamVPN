package dev.cluvex.zedsecure.desktop

import dev.cluvex.zedsecure.desktop.platform.DesktopKeyValueStore
import dev.cluvex.zedsecure.desktop.platform.DesktopPlatform
import dev.cluvex.zedsecure.desktop.platform.DesktopSamPrefs
import dev.cluvex.zedsecure.desktop.platform.DesktopSettings
import dev.cluvex.zedsecure.ui.sam.SamMemPrefs
import java.io.File
import java.io.FileInputStream
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The first-run intro and setup must come once: their flags have to survive a restart. */
class FirstRunFlagTest {
    private val dir: File = Files.createTempDirectory("samvpn-firstrun-").toFile()

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun extra() = DesktopSamPrefs(DesktopKeyValueStore(DesktopSamPrefs.FILE, durable = true, dir = dir))

    @Test
    fun introFlagSurvivesARestart() {
        val firstRun = extra()
        assertNull(firstRun.get(INTRO_KEY), "a fresh install has not seen the intro")
        firstRun.set(INTRO_KEY, "1")

        // A restart: nothing in memory, a new store reading the same folder.
        SamMemPrefs.map.clear()
        assertEquals("1", extra().get(INTRO_KEY))
        assertEquals("1", extra().get(INTRO_KEY), "still there on the run after that")
    }

    @Test
    fun desktopPlatformKeepsItsFlagsOnDisk() {
        val previous = System.getProperty(DesktopKeyValueStore.CONFIG_DIR_PROPERTY)
        System.setProperty(DesktopKeyValueStore.CONFIG_DIR_PROPERTY, dir.absolutePath)
        try {
            DesktopPlatform.setSamPref(INTRO_KEY, "1")
            SamMemPrefs.map.clear()
            assertEquals("1", extra().get(INTRO_KEY), "DesktopPlatform must write the flag to disk, not only to memory")
        } finally {
            if (previous == null) System.clearProperty(DesktopKeyValueStore.CONFIG_DIR_PROPERTY)
            else System.setProperty(DesktopKeyValueStore.CONFIG_DIR_PROPERTY, previous)
        }
    }

    @Test
    fun setupDoneSurvivesRestarts() {
        fun settings() = DesktopSettings(DesktopKeyValueStore("settings", durable = true, dir = dir))
        val first = settings()
        assertEquals(0, first.settings.value.onboardingVersion)
        first.update { it.copy(onboardingVersion = 2) }

        assertEquals(2, settings().settings.value.onboardingVersion, "second start")
        assertEquals(2, settings().settings.value.onboardingVersion, "third start, after the one-time migrations")
    }

    @Test
    fun savesWhileAnotherProgramReadsTheFile() {
        val store = DesktopKeyValueStore(DesktopSamPrefs.FILE, durable = true, dir = dir)
        store.putString("seen", "1")
        val file = File(dir, "${DesktopSamPrefs.FILE}.properties")
        // An antivirus or indexer reading the file: on Windows the atomic rename over it is refused.
        FileInputStream(file).use {
            store.putString(INTRO_KEY, "1")
        }
        val reread = DesktopKeyValueStore(DesktopSamPrefs.FILE, durable = true, dir = dir)
        assertEquals("1", reread.getString(INTRO_KEY))
        assertEquals("1", reread.getString("seen"))
    }

    private companion object {
        const val INTRO_KEY = "sam_intro_v1"
    }
}
