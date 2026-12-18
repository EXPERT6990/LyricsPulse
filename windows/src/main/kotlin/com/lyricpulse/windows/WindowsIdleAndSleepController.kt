package com.lyricpulse.windows

import com.lyricpulse.desktop.DesktopIdleAndSleepController
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinUser
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class WindowsIdleAndSleepController : DesktopIdleAndSleepController {

    private val preventSleep = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "LyricPulse-WinSleepInhibit").apply { isDaemon = true }
    }
    private var keepAliveTask: ScheduledFuture<*>? = null

    init {
        // SetThreadExecutionState is bound to the calling Win32 thread; refresh periodically on a dedicated thread.
        keepAliveTask = executor.scheduleAtFixedRate(
            {
                runCatching {
                    val flags = if (preventSleep.get()) {
                        WinBase.ES_CONTINUOUS or WinBase.ES_DISPLAY_REQUIRED or WinBase.ES_SYSTEM_REQUIRED
                    } else {
                        WinBase.ES_CONTINUOUS
                    }
                    Kernel32.INSTANCE.SetThreadExecutionState(flags)
                }
            },
            0L,
            25_000L,
            TimeUnit.MILLISECONDS
        )
    }

    override fun getUserIdleTimeMs(): Long {
        return runCatching {
            val info = WinUser.LASTINPUTINFO().apply {
                cbSize = size()
            }
            if (!User32.INSTANCE.GetLastInputInfo(info)) {
                return@runCatching 0L
            }
            val nowTicks = Kernel32.INSTANCE.GetTickCount().toLong() and 0xFFFFFFFFL
            val lastTicks = info.dwTime.toLong() and 0xFFFFFFFFL
            (nowTicks - lastTicks) and 0xFFFFFFFFL
        }.getOrDefault(0L)
    }

    override fun setPreventDisplaySleep(prevent: Boolean) {
        val changed = preventSleep.getAndSet(prevent) != prevent
        if (!changed) return
        executor.execute {
            runCatching {
                val flags = if (prevent) {
                    WinBase.ES_CONTINUOUS or WinBase.ES_DISPLAY_REQUIRED or WinBase.ES_SYSTEM_REQUIRED
                } else {
                    WinBase.ES_CONTINUOUS
                }
                Kernel32.INSTANCE.SetThreadExecutionState(flags)
            }
        }
    }

    override fun dispose() {
        preventSleep.set(false)
        runCatching {
            executor.execute {
                runCatching { Kernel32.INSTANCE.SetThreadExecutionState(WinBase.ES_CONTINUOUS) }
            }
            keepAliveTask?.cancel(false)
            executor.shutdown()
        }
    }
}
