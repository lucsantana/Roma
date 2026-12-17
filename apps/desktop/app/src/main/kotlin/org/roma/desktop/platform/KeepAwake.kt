// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.desktop.platform

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase
import java.util.concurrent.Executors

/**
 * Keeps the computer from sleeping while Roma transmits or listens (a 37 s SSTV image must not be cut).
 * Windows: SetThreadExecutionState on one dedicated thread. Linux: a systemd-inhibit lock, when available.
 */
object KeepAwake {
    private val windowsThread by lazy { Executors.newSingleThreadExecutor { Thread(it, "roma-keep-awake").apply { isDaemon = true } } }
    private var inhibitor: Process? = null
    private var held = false

    init { Runtime.getRuntime().addShutdownHook(Thread { inhibitor?.destroy() }) }

    @Synchronized fun hold(on: Boolean) {
        if (on == held) return
        held = on
        if (RomaPaths.isWindows) {
            val flags = if (on) WinBase.ES_CONTINUOUS or WinBase.ES_SYSTEM_REQUIRED else WinBase.ES_CONTINUOUS
            windowsThread.execute { runCatching { Kernel32.INSTANCE.SetThreadExecutionState(flags) } }
        } else if (on) {
            inhibitor = runCatching {
                ProcessBuilder("systemd-inhibit", "--what=sleep:idle", "--who=ROMA", "--why=Transmitindo ou ouvindo áudio",
                               "--mode=block", "sleep", "infinity").redirectErrorStream(true).start()
            }.getOrNull()
        } else {
            inhibitor?.destroy(); inhibitor = null
        }
    }
}
