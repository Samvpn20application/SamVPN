package dev.cluvex.zedsecure.desktop

import dev.cluvex.zedsecure.desktop.platform.DesktopLifecycleLog
import dev.cluvex.zedsecure.desktop.platform.DesktopVpn
import dev.cluvex.zedsecure.desktop.platform.SingleInstance
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Every way SamVPN ends goes through here: tray Quit, closing the window, `SamVPN --quit`, a crash on
 * the UI thread, and the JVM being told to stop (sign-out, shutdown, Ctrl+C).
 *
 * Before, quitting ran the whole teardown on the UI thread and then waited for every other thread to
 * finish. One stuck thread (a connection still retrying, an administrator prompt nobody answered)
 * kept an invisible SamVPN alive that still held the single-instance lock, so every later launch only
 * poked it and nothing opened until the PC restarted. Now the teardown has a time limit, the lock is
 * given back, and the process always ends.
 */
object DesktopExit {
    private const val CLEANUP_LIMIT_MS = 12_000L
    private const val HOOK_CLEANUP_LIMIT_MS = 8_000L
    private const val HALT_AFTER_MS = 10_000L
    private const val RESCUE_LIMIT_MS = 3_000L

    private val requested = AtomicBoolean(false)
    private val cleaned = AtomicBoolean(false)

    /** Quit was asked for; later launches wait for this run to end instead of signalling it. */
    fun requested(reason: String) {
        if (!requested.compareAndSet(false, true)) return
        SingleInstance.markClosing()
        DesktopLifecycleLog.write("quit: $reason")
    }

    /** Stops every engine, puts the system proxy back, and closes the administrator helper, within [limitMs]. */
    fun cleanUp(limitMs: Long = CLEANUP_LIMIT_MS) {
        if (!cleaned.compareAndSet(false, true)) return
        val worker = Thread({ runCatching { DesktopVpn.shutdown() } }, "desktop-quit").apply { isDaemon = true }
        worker.start()
        worker.join(limitMs)
        if (worker.isAlive) {
            DesktopLifecycleLog.write("quit: engines did not stop within ${limitMs / 1000}s; quitting anyway")
            // Closing the link ends the administrator helper, which takes the tunnel down with it.
            val rescue = Thread({
                runCatching { dev.cluvex.zedsecure.desktop.core.WindowsElevation.close() }
                runCatching { dev.cluvex.zedsecure.desktop.core.SystemProxy.clearIfSetThisRun() }
            }, "desktop-quit-rescue").apply { isDaemon = true }
            rescue.start()
            rescue.join(RESCUE_LIMIT_MS)
        }
    }

    /** Ends the process after the window is gone. Never returns. */
    fun finish(code: Int = 0): Nothing {
        requested(if (code == 0) "window closed" else "the window failed")
        cleanUp()
        SingleInstance.release()
        DesktopLifecycleLog.write("exit ($code)")
        haltIfStuck()
        exitProcess(code)
    }

    /** Shutdown hook: sign-out, Windows shutdown, Ctrl+C, a kill the JVM still sees. */
    fun onJvmShutdown() {
        requested("the system asked SamVPN to stop")
        cleanUp(HOOK_CLEANUP_LIMIT_MS)
        SingleInstance.release()
    }

    private fun haltIfStuck() {
        Thread({
            runCatching { Thread.sleep(HALT_AFTER_MS) }
            DesktopLifecycleLog.write("exit: shutdown hooks hung; forcing the process to end")
            Runtime.getRuntime().halt(0)
        }, "desktop-halt").apply { isDaemon = true }.start()
    }
}
