package dev.cluvex.zedsecure.desktop.core

import dev.cluvex.zedsecure.desktop.platform.DesktopLifecycleLog
import java.io.File
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * What a SamVPN run that was killed, crashed, or lost power can leave behind: engines (xray, tor,
 * psiphon, ...) still running out of the work folder and holding the local ports, and the system proxy
 * still pointing at them. Windows does not end a program's children with it, so these used to stay
 * until the PC restarted. This runs once at start, before any connection of this run.
 */
object DesktopLeftovers {
    private val ownStart: Instant? = ProcessHandle.current().info().startInstant().orElse(null)

    fun clean(work: File = PrivateDirs.work) {
        val ended = runCatching { endOrphanEngines(work) }.getOrDefault(emptyList())
        if (ended.isNotEmpty()) DesktopLifecycleLog.write("ended engines an earlier run left running: ${ended.joinToString()}")
        if (runCatching { SystemProxy.restoreIfLeftBehind() }.getOrDefault(false)) {
            DesktopLifecycleLog.write("turned off the system proxy an earlier run left pointing at SamVPN")
        }
    }

    private fun endOrphanEngines(work: File): List<String> {
        val root = runCatching { work.canonicalFile }.getOrElse { work.absoluteFile }
        val me = ProcessHandle.current().pid()
        val stale = ProcessHandle.allProcesses().filter { handle ->
            if (handle.pid() == me) return@filter false
            val info = handle.info()
            val command = info.command().orElse(null) ?: return@filter false
            val started = info.startInstant().orElse(null)
            isOrphanEngine(File(command), root, started, ownStart)
        }.toList()
        return stale.mapNotNull { handle ->
            val name = handle.info().command().map { File(it).name }.orElse("pid ${handle.pid()}")
            handle.descendants().forEach { it.destroyForcibly() }
            handle.destroyForcibly()
            runCatching { handle.onExit().get(3, TimeUnit.SECONDS) }
            if (handle.isAlive) null else "$name (${handle.pid()})"
        }
    }

}

/** A program run out of the work folder [root] that started before [ownStart] (this SamVPN, or this helper). */
internal fun isOrphanEngine(command: File, root: File, started: Instant?, ownStart: Instant?): Boolean {
    val path = runCatching { command.canonicalFile }.getOrElse { command.absoluteFile }
    val folder = runCatching { root.canonicalFile }.getOrElse { root.absoluteFile }
    if (!path.startsWith(folder)) return false
    if (started == null || ownStart == null) return false
    return started.isBefore(ownStart)
}
