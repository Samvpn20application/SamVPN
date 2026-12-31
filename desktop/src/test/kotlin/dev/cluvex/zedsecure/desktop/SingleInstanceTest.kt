package dev.cluvex.zedsecure.desktop

import dev.cluvex.zedsecure.desktop.platform.InstanceLock
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SingleInstanceTest {
    private val dir: File = Files.createTempDirectory("samvpn-instance-").toFile()
    private val held = mutableListOf<InstanceLock>()
    private var ghost: Process? = null

    @AfterTest
    fun cleanUp() {
        held.forEach { it.release() }
        ghost?.destroyForcibly()
        dir.deleteRecursively()
    }

    private fun own(graceMs: Long = 60_000): InstanceLock {
        val claim = InstanceLock.claim(dir, patienceMs = 2_000, startingGraceMs = graceMs)
        assertIs<InstanceLock.Claim.Owner>(claim)
        return claim.lock.also { held += it }
    }

    @Test
    fun aSecondLaunchShowsTheRunningWindow() {
        val first = own()
        first.ready = true
        assertEquals(InstanceLock.Claim.Signalled, InstanceLock.claim(dir, patienceMs = 2_000))
    }

    @Test
    fun aRunStillStartingIsNotReplaced() {
        own()
        assertEquals(InstanceLock.Claim.Signalled, InstanceLock.claim(dir, patienceMs = 2_000))
    }

    @Test
    fun theLockIsFreeAgainAfterRelease() {
        own().release()
        held.clear()
        own()
    }

    @Test
    fun aStuckRunInThisProcessIsNeverKilledAndTheLaunchStillStarts() {
        own(graceMs = 0)
        val claim = InstanceLock.claim(dir, patienceMs = 1_500)
        assertEquals(InstanceLock.Claim.Unlocked, claim)
    }

    @Test
    fun aClosingRunIsWaitedFor() {
        val first = own()
        first.ready = true
        first.markClosing()
        Thread {
            Thread.sleep(700)
            first.release()
        }.start()
        val claim = InstanceLock.claim(dir, patienceMs = 5_000)
        assertIs<InstanceLock.Claim.Owner>(claim)
        held += claim.lock
        assertEquals(null, claim.replaced, "a run that is quitting on its own is not ended")
    }

    /** The bug: an earlier SamVPN that holds the lock but never shows a window swallowed every launch. */
    @Test
    fun aHungEarlierRunIsEndedAndThisLaunchTakesOver() {
        val process = startGhost()
        val claim = InstanceLock.claim(dir, patienceMs = 15_000)
        assertIs<InstanceLock.Claim.Owner>(claim)
        held += claim.lock
        assertEquals(process.pid(), claim.replaced)
        assertTrue(process.waitFor(5, TimeUnit.SECONDS))
        assertFalse(process.isAlive)
    }

    @Test
    fun onlySamVpnOrItsJvmIsEnded() {
        assertTrue(InstanceLock.looksLikeSamVpn("""C:\Program Files\SamVPN\SamVPN.exe"""))
        assertTrue(InstanceLock.looksLikeSamVpn("/usr/lib/jvm/temurin-17/bin/java"))
        assertTrue(InstanceLock.looksLikeSamVpn("""C:\jdk\bin\javaw.exe"""))
        assertFalse(InstanceLock.looksLikeSamVpn("""C:\Windows\explorer.exe"""))
        assertFalse(InstanceLock.looksLikeSamVpn(""))
    }

    /** A separate JVM that takes the lock and answers no one, like a SamVPN hung while quitting. */
    private fun startGhost(): Process {
        val source = File(dir, "Ghost.java")
        source.writeText(GHOST)
        val java = ProcessHandle.current().info().command().orElse(null)
            ?: File(System.getProperty("java.home"), "bin/java").path
        val process = ProcessBuilder(java, source.absolutePath, dir.absolutePath)
            .redirectErrorStream(true)
            .redirectOutput(File(dir, "ghost.out"))
            .start()
        ghost = process
        val deadline = System.currentTimeMillis() + 60_000
        while (!File(dir, "ghost.ready").isFile) {
            check(process.isAlive) { "ghost exited: " + File(dir, "ghost.out").readText() }
            check(System.currentTimeMillis() < deadline) { "ghost did not start" }
            Thread.sleep(100)
        }
        return process
    }

    private companion object {
        val GHOST = """
            import java.io.*;
            import java.net.*;
            import java.nio.channels.*;

            public class Ghost {
                public static void main(String[] args) throws Exception {
                    File dir = new File(args[0]);
                    FileChannel channel = new RandomAccessFile(new File(dir, "${InstanceLock.LOCK_FILE}"), "rw").getChannel();
                    FileLock lock = channel.tryLock();
                    if (lock == null) System.exit(3);
                    ServerSocket server = new ServerSocket(0, 8, InetAddress.getLoopbackAddress());
                    write(new File(dir, "${InstanceLock.PORT_FILE}"), String.valueOf(server.getLocalPort()));
                    write(new File(dir, "${InstanceLock.PID_FILE}"), String.valueOf(ProcessHandle.current().pid()));
                    write(new File(dir, "ghost.ready"), "1");
                    java.util.List<Socket> kept = new java.util.ArrayList<>();
                    while (true) kept.add(server.accept());
                }

                static void write(File f, String text) throws IOException {
                    try (FileWriter w = new FileWriter(f)) { w.write(text); }
                }
            }
        """.trimIndent()
    }
}
