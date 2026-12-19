package com.lyricpulse.linux

import com.lyricpulse.desktop.DesktopIdleAndSleepController
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Linux idle monitoring & OS display sleep inhibition for Always-On Display (AOD) & Keep-Screen-On.
 * Supports GNOME Mutter IdleMonitor, xprintidle, X11 libXss, org.freedesktop.ScreenSaver D-Bus, and systemd-inhibit.
 */
class LinuxIdleAndInhibitController : DesktopIdleAndSleepController {

    private val preventingSleep = AtomicBoolean(false)

    @Volatile
    private var dbusInhibitCookie: String? = null

    @Volatile
    private var systemdInhibitProcess: Process? = null

    override fun getUserIdleTimeMs(): Long {
        queryGnomeIdleTimeMs()?.let { return it }
        queryXprintIdleMs()?.let { return it }
        queryX11XssIdleMs()?.let { return it }
        return 0L
    }

    override fun setPreventDisplaySleep(prevent: Boolean) {
        val changed = preventingSleep.getAndSet(prevent) != prevent
        if (!changed) return

        if (prevent) {
            val cookie = runCommand(
                "gdbus", "call", "--session",
                "--dest", "org.freedesktop.ScreenSaver",
                "--object-path", "/org/freedesktop/ScreenSaver",
                "--method", "org.freedesktop.ScreenSaver.Inhibit",
                "LyricPulse",
                "Stage and OLED Always-On Display"
            )?.let { out ->
                Regex("""\b(\d+)\b""").find(out)?.groupValues?.getOrNull(1)
            }
            dbusInhibitCookie = cookie

            if (cookie == null && systemdInhibitProcess == null) {
                runCatching {
                    systemdInhibitProcess = ProcessBuilder(
                        "systemd-inhibit",
                        "--what=idle",
                        "--who=LyricPulse",
                        "--why=LyricPulse Keep-Screen-On / AOD",
                        "--mode=block",
                        "sleep",
                        "86400"
                    ).start()
                }
            }
        } else {
            val cookie = dbusInhibitCookie
            dbusInhibitCookie = null
            if (cookie != null) {
                runCommand(
                    "gdbus", "call", "--session",
                    "--dest", "org.freedesktop.ScreenSaver",
                    "--object-path", "/org/freedesktop/ScreenSaver",
                    "--method", "org.freedesktop.ScreenSaver.UnInhibit",
                    cookie
                )
            }
            runCatching { systemdInhibitProcess?.destroyForcibly() }
            systemdInhibitProcess = null
        }
    }

    override fun dispose() {
        setPreventDisplaySleep(false)
    }

    private fun queryGnomeIdleTimeMs(): Long? {
        val out = runCommand(
            "gdbus", "call", "--session",
            "--dest", "org.gnome.Mutter.IdleMonitor",
            "--object-path", "/org/gnome/Mutter/IdleMonitor/Core",
            "--method", "org.gnome.Mutter.IdleMonitor.GetIdletime"
        ) ?: return null
        return Regex("""(\d+)""").find(out)?.groupValues?.getOrNull(1)?.toLongOrNull()
    }

    private fun queryXprintIdleMs(): Long? {
        if (System.getenv("DISPLAY").isNullOrBlank()) return null
        val out = runCommand("xprintidle") ?: return null
        return out.trim().toLongOrNull()
    }

    private fun queryX11XssIdleMs(): Long? {
        if (System.getenv("DISPLAY").isNullOrBlank()) return null
        return X11ScreenSaverBridge.queryIdleMs()
    }

    private fun runCommand(vararg args: String): String? {
        return runCatching {
            val p = ProcessBuilder(*args).redirectErrorStream(true).start()
            if (!p.waitFor(700L, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly()
                return@runCatching null
            }
            if (p.exitValue() != 0) return@runCatching null
            p.inputStream.bufferedReader(Charsets.UTF_8).readText()
        }.getOrNull()
    }
}

private object X11ScreenSaverBridge {
    @Structure.FieldOrder("window", "state", "kind", "til_or_since", "idle", "event_mask")
    class XScreenSaverInfo : Structure() {
        @JvmField var window: Long = 0L
        @JvmField var state: Int = 0
        @JvmField var kind: Int = 0
        @JvmField var til_or_since: Long = 0L
        @JvmField var idle: Long = 0L
        @JvmField var event_mask: Long = 0L
    }

    private interface X11Lib : Library {
        fun XOpenDisplay(displayName: String?): Pointer?
        fun XDefaultRootWindow(display: Pointer): Long
        fun XCloseDisplay(display: Pointer): Int
    }

    private interface XssLib : Library {
        fun XScreenSaverAllocInfo(): XScreenSaverInfo?
        fun XScreenSaverQueryInfo(display: Pointer, drawable: Long, saverInfo: XScreenSaverInfo): Int
    }

    private val libs: Pair<X11Lib, XssLib>? by lazy {
        runCatching {
            val x11 = Native.load("X11", X11Lib::class.java)
            val xss = Native.load("Xss", XssLib::class.java)
            x11 to xss
        }.getOrNull()
    }

    fun queryIdleMs(): Long? {
        val (x11, xss) = libs ?: return null
        val display = x11.XOpenDisplay(null) ?: return null
        return try {
            val info = xss.XScreenSaverAllocInfo() ?: return null
            val root = x11.XDefaultRootWindow(display)
            if (xss.XScreenSaverQueryInfo(display, root, info) != 0) {
                info.idle.coerceAtLeast(0L)
            } else {
                null
            }
        } finally {
            runCatching { x11.XCloseDisplay(display) }
        }
    }
}
