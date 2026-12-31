package dev.cluvex.zedsecure.desktop.platform

import dev.cluvex.zedsecure.core.LogBus
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * A short file log of start and quit (`logs/lifecycle.log` in the settings folder). The window and the
 * in-app log are gone when start or quit goes wrong, so this is what is left to read afterwards.
 */
object DesktopLifecycleLog {
    private const val MAX_BYTES = 128L * 1024
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    private val pid = ProcessHandle.current().pid()

    val file: File get() = File(DesktopKeyValueStore.configDir(), "logs/lifecycle.log")

    @Synchronized
    fun write(message: String) {
        runCatching { LogBus.append("I/Desktop $message") }
        runCatching {
            val target = file
            target.parentFile.mkdirs()
            if (target.length() > MAX_BYTES) {
                val old = File(target.parentFile, "lifecycle.old.log")
                old.delete()
                target.renameTo(old)
            }
            target.appendText("${LocalDateTime.now().format(stamp)} [$pid] $message\n")
        }
    }
}
