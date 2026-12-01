package dev.zapette.desktop

import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.Rectangle

class Fullscreen(private val window: Frame) {
    var isActive = false
        private set

    private var savedStyle = 0
    private var savedRect: WinDef.RECT? = null
    private var savedBounds: Rectangle? = null
    private var savedState = Frame.NORMAL

    fun toggle() = if (isActive) exit() else enter()

    fun enter() {
        if (isActive) return
        if (Platform.isWindows()) enterWindows() else enterGeneric()
        isActive = true
    }

    fun exit() {
        if (!isActive) return
        if (Platform.isWindows()) exitWindows() else exitGeneric()
        isActive = false
    }

    private fun enterWindows() {
        val user32 = User32.INSTANCE
        val hwnd = WinDef.HWND(Native.getComponentPointer(window))
        savedStyle = user32.GetWindowLong(hwnd, WinUser.GWL_STYLE)
        savedRect = WinDef.RECT().also { user32.GetWindowRect(hwnd, it) }
        val info = WinUser.MONITORINFO()
        user32.GetMonitorInfo(user32.MonitorFromWindow(hwnd, WinUser.MONITOR_DEFAULTTONEAREST), info)
        user32.SetWindowLong(hwnd, WinUser.GWL_STYLE, savedStyle and (WinUser.WS_CAPTION or WinUser.WS_THICKFRAME).inv())
        val r = info.rcMonitor
        user32.SetWindowPos(hwnd, null, r.left, r.top, r.right - r.left, r.bottom - r.top, SWP_FLAGS)
    }

    private fun exitWindows() {
        val user32 = User32.INSTANCE
        val hwnd = WinDef.HWND(Native.getComponentPointer(window))
        user32.SetWindowLong(hwnd, WinUser.GWL_STYLE, savedStyle)
        val r = savedRect ?: return
        user32.SetWindowPos(hwnd, null, r.left, r.top, r.right - r.left, r.bottom - r.top, SWP_FLAGS)
    }

    private fun enterGeneric() {
        savedState = window.extendedState
        savedBounds = window.bounds
        window.bounds = window.graphicsConfiguration?.bounds
            ?: GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    }

    private fun exitGeneric() {
        savedBounds?.let { window.bounds = it }
        window.extendedState = savedState
    }

    private companion object {
        const val SWP_FLAGS = WinUser.SWP_NOZORDER or WinUser.SWP_NOACTIVATE or WinUser.SWP_FRAMECHANGED
    }
}
