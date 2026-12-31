package dev.cluvex.zedsecure.desktop.platform

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.util.concurrent.TimeUnit

/**
 * One SamVPN per user. The first run holds `instance.lock` and answers on a loopback port; a second
 * launch asks it to show its window and exits.
 *
 * A run that holds the lock but can no longer show a window (it hangs while quitting, or its window
 * never came up) used to swallow every later launch until the PC restarted. Now the holder answers
 * how it is doing, and a holder that does not answer, or that has been stuck for too long, is ended
 * so this launch can take over.
 */
object SingleInstance {
    private val _showRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val showRequests: SharedFlow<Unit> = _showRequests

    private val _quitRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val quitRequests: SharedFlow<Unit> = _quitRequests

    @Volatile private var held: InstanceLock? = null

    fun claim(): Boolean {
        val dir = runCatching { DesktopKeyValueStore.configDir().apply { mkdirs() } }.getOrNull() ?: return true
        return when (val result = InstanceLock.claim(dir, onShow = { _showRequests.tryEmit(Unit) }, onQuit = { _quitRequests.tryEmit(Unit) })) {
            is InstanceLock.Claim.Owner -> {
                held = result.lock
                DesktopLifecycleLog.write("instance lock taken" + (result.replaced?.let { " (ended a stuck SamVPN, pid $it)" } ?: ""))
                true
            }
            InstanceLock.Claim.Signalled -> false
            InstanceLock.Claim.Unlocked -> {
                DesktopLifecycleLog.write("instance lock could not be taken; starting without it")
                true
            }
        }
    }

    /** The window is on screen and answers show requests. */
    fun markReady() { held?.ready = true }

    /** Quitting: later launches wait for this run to end instead of only signalling it. */
    fun markClosing() { held?.markClosing() }

    fun release() {
        held?.release()
        held = null
    }

    /** `SamVPN --quit`: asks the running SamVPN to quit. True when one answered. */
    fun requestQuit(): Boolean {
        val dir = runCatching { DesktopKeyValueStore.configDir() }.getOrNull() ?: return false
        return InstanceLock.ask(dir, InstanceLock.QUIT) != null
    }
}

class InstanceLock private constructor(
    private val dir: File,
    private val channel: FileChannel,
    private val lock: FileLock,
    private val server: ServerSocket,
    private val onShow: () -> Unit,
    private val onQuit: () -> Unit,
    private val startingGraceMs: Long,
) {
    sealed interface Claim {
        data class Owner(val lock: InstanceLock, val replaced: Long? = null) : Claim
        data object Signalled : Claim
        data object Unlocked : Claim
    }

    @Volatile var ready = false
    @Volatile private var closingSince = 0L
    private val startedAt = System.currentTimeMillis()

    fun markClosing() {
        if (closingSince == 0L) closingSince = System.currentTimeMillis()
    }

    private fun state(): String {
        val now = System.currentTimeMillis()
        return when {
            closingSince != 0L -> if (now - closingSince > CLOSING_PATIENCE_MS) STUCK else CLOSING
            ready -> OK
            now - startedAt < startingGraceMs -> STARTING
            else -> STUCK
        }
    }

    private fun serve() {
        while (!server.isClosed) {
            val client = runCatching { server.accept() }.getOrNull() ?: continue
            runCatching {
                client.use { c ->
                    c.soTimeout = 2_000
                    val line = c.getInputStream().bufferedReader().readLine()
                    val answer = state()
                    c.getOutputStream().apply {
                        write("$answer\n".toByteArray())
                        flush()
                    }
                    when (line) {
                        SHOW -> if (answer == OK || answer == STARTING) onShow()
                        QUIT -> onQuit()
                    }
                }
            }
        }
    }

    fun release() {
        runCatching { server.close() }
        File(dir, PORT_FILE).delete()
        File(dir, PID_FILE).delete()
        runCatching { lock.release() }
        runCatching { channel.close() }
    }

    companion object {
        const val SHOW = "SHOW"
        const val QUIT = "QUIT"
        const val OK = "OK"
        const val STARTING = "STARTING"
        const val CLOSING = "CLOSING"
        const val STUCK = "STUCK"

        const val LOCK_FILE = "instance.lock"
        const val PORT_FILE = "instance.port"
        const val PID_FILE = "instance.pid"

        private const val CLOSING_PATIENCE_MS = 15_000L
        private const val DEFAULT_STARTING_GRACE_MS = 60_000L
        private const val ASK_TIMEOUT_MS = 2_000

        /**
         * Takes the lock in [dir], or reaches the run that holds it. Gives up after [patienceMs] and
         * lets this run start without the lock rather than leave the user with nothing on screen.
         */
        fun claim(
            dir: File,
            onShow: () -> Unit = {},
            onQuit: () -> Unit = {},
            patienceMs: Long = 12_000,
            startingGraceMs: Long = DEFAULT_STARTING_GRACE_MS,
        ): Claim {
            dir.mkdirs()
            val deadline = System.currentTimeMillis() + patienceMs
            var replaced: Long? = null
            while (true) {
                tryOwn(dir, onShow, onQuit, startingGraceMs)?.let { return Claim.Owner(it, replaced) }
                if (System.currentTimeMillis() > deadline) return Claim.Unlocked
                when (ask(dir, SHOW)) {
                    OK, STARTING -> return Claim.Signalled
                    CLOSING -> Thread.sleep(250)
                    else -> {
                        // No answer, or a run that is stuck: it can never show a window again.
                        val pid = readPid(dir)
                        if (pid != null && endStuck(pid)) replaced = pid else Thread.sleep(250)
                    }
                }
            }
        }

        private fun tryOwn(dir: File, onShow: () -> Unit, onQuit: () -> Unit, startingGraceMs: Long): InstanceLock? {
            val channel = runCatching { RandomAccessFile(File(dir, LOCK_FILE), "rw").channel }.getOrNull() ?: return null
            val lock = try {
                channel.tryLock()
            } catch (_: OverlappingFileLockException) {
                null
            } catch (_: Exception) {
                null
            }
            if (lock == null) {
                runCatching { channel.close() }
                return null
            }
            val server = runCatching { ServerSocket(0, 8, InetAddress.getLoopbackAddress()) }.getOrElse {
                runCatching { lock.release() }
                runCatching { channel.close() }
                return null
            }
            runCatching { File(dir, PORT_FILE).writeText(server.localPort.toString()) }
            runCatching { File(dir, PID_FILE).writeText(ProcessHandle.current().pid().toString()) }
            val owned = InstanceLock(dir, channel, lock, server, onShow, onQuit, startingGraceMs)
            Thread({ owned.serve() }, "single-instance").apply { isDaemon = true }.start()
            return owned
        }

        /** Sends [command] to the run holding the lock in [dir]; its state, or null when nothing answered. */
        fun ask(dir: File, command: String): String? {
            val port = runCatching { File(dir, PORT_FILE).readText().trim().toInt() }.getOrNull() ?: return null
            return runCatching {
                Socket().use { s ->
                    s.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), ASK_TIMEOUT_MS)
                    s.soTimeout = ASK_TIMEOUT_MS
                    s.getOutputStream().apply {
                        write("$command\n".toByteArray())
                        flush()
                    }
                    s.getInputStream().bufferedReader().readLine()?.trim()
                }
            }.getOrNull()
        }

        private fun readPid(dir: File): Long? = runCatching { File(dir, PID_FILE).readText().trim().toLong() }.getOrNull()

        /** Ends the stuck SamVPN [pid]; never this process and never a program that is not SamVPN or a JVM. */
        internal fun endStuck(pid: Long): Boolean {
            if (pid == ProcessHandle.current().pid()) return false
            val handle = ProcessHandle.of(pid).orElse(null) ?: return false
            if (!handle.isAlive) return false
            val command = handle.info().command().orElse("")
            if (!looksLikeSamVpn(command)) return false
            handle.destroyForcibly()
            runCatching { handle.onExit().get(5, TimeUnit.SECONDS) }
            return !handle.isAlive
        }

        internal fun looksLikeSamVpn(command: String): Boolean {
            val name = File(command.replace('\\', '/')).name.lowercase()
            return name.startsWith("samvpn") || name.startsWith("java")
        }
    }
}
