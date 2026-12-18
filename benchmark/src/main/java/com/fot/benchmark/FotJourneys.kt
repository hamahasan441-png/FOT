package com.fot.benchmark

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until

const val FOT_PACKAGE = "com.fot.app"
private const val UI_TIMEOUT_MS = 15_000L
private const val RUN_TIMEOUT_MS = 60_000L

fun MacrobenchmarkScope.waitForText(text: String, timeoutMs: Long = UI_TIMEOUT_MS): UiObject2 =
    device.wait(Until.findObject(By.text(text)), timeoutMs)
        ?: error("FOT UI: text not found: $text")

fun MacrobenchmarkScope.waitForDescContains(desc: String, timeoutMs: Long = UI_TIMEOUT_MS): UiObject2 =
    device.wait(Until.findObject(By.descContains(desc)), timeoutMs)
        ?: error("FOT UI: description not found: $desc")

/** Starts the app from the launcher and waits until the terminal chart is on screen. */
fun MacrobenchmarkScope.launchTerminal() {
    pressHome()
    startActivityAndWait()
    device.waitForIdle()
    waitForDescContains("Interactive chart")
}

/** True when the node is fully on screen with a safe margin (not clipped at a row edge). */
private fun MacrobenchmarkScope.isFullyVisible(node: UiObject2): Boolean {
    val bounds = node.visibleBounds
    return bounds.width() >= 60 && bounds.left >= 8 && bounds.right <= device.displayWidth - 8
}

/**
 * Clicks [text] inside a horizontally scrolling row. Compose keeps off-screen row items in the
 * accessibility hierarchy with clipped bounds, so a plain findObject().click() can tap a point
 * outside the screen. Swipes the row at [anchorText]'s vertical centre (or [fallbackYFraction]
 * of the display height) until the target is fully visible.
 */
private fun MacrobenchmarkScope.clickInHorizontalRow(
    text: String,
    anchorText: String,
    fallbackYFraction: Float,
    maxSwipes: Int = 10,
) {
    fun findVisible(): UiObject2? = device.findObjects(By.text(text)).firstOrNull { isFullyVisible(it) }
    var target = findVisible()
    var attempts = 0
    while (target == null && attempts < maxSwipes) {
        val anchor = device.findObject(By.text(anchorText))
        val y = anchor?.visibleBounds?.centerY() ?: (device.displayHeight * fallbackYFraction).toInt()
        device.swipe(
            (device.displayWidth * 0.88f).toInt(), y,
            (device.displayWidth * 0.12f).toInt(), y,
            20,
        )
        // Compose treats a tap during a settling scroll as "stop scroll", not as a click.
        SystemClock.sleep(500)
        device.waitForIdle()
        target = findVisible()
        attempts++
    }
    val node = target ?: error("FOT UI: '$text' not fully visible after $maxSwipes swipes")
    if (attempts > 0) SystemClock.sleep(300)
    node.click()
}

/** Opens Quant OS from the terminal toolbar (scrolls the compact toolbar if needed). */
fun MacrobenchmarkScope.openQuantOs() {
    clickInHorizontalRow(text = "Quant OS", anchorText = "1", fallbackYFraction = 0.18f)
    // The "FOT QUANT OS" header sits under the status-bar region on phones (not exposed as a
    // visible UiAutomator node), so wait for the visible "Live Chart" destination chip instead.
    SystemClock.sleep(700)
    if (device.findObject(By.text("Live Chart")) == null) {
        // One retry: a tap that landed while the toolbar was settling only stops the scroll.
        device.findObjects(By.text("Quant OS")).firstOrNull { isFullyVisible(it) }?.click()
    }
    waitForText("Live Chart")
    device.waitForIdle()
}

/** Opens the Backtest Lab destination inside Quant OS. */
fun MacrobenchmarkScope.openBacktestLab() {
    openQuantOs()
    clickInHorizontalRow(text = "Backtest Lab", anchorText = "Live Chart", fallbackYFraction = 0.12f)
    waitForText("Run Backtest Lab")
    device.waitForIdle()
}

/** Clicks Run Backtest Lab and waits until the run message is shown. */
fun MacrobenchmarkScope.runBacktestLabToResult() {
    waitForText("Run Backtest Lab").click()
    device.wait(Until.findObject(By.textContains("Backtest Lab run")), RUN_TIMEOUT_MS)
        ?: error("FOT UI: Backtest Lab run result not shown")
    device.waitForIdle()
}

/**
 * Performs [gestures] gestures on the terminal chart (default 100): alternating horizontal pan
 * swipes and two-finger pinch zoom gestures, the same gesture path as touch pan/zoom.
 */
fun MacrobenchmarkScope.panZoomTerminal(gestures: Int = 100) {
    val chart = waitForDescContains("Interactive chart")
    val bounds = chart.visibleBounds
    val centerX = bounds.centerX()
    val centerY = bounds.centerY()
    val travel = (bounds.width() * 0.28f).toInt().coerceAtLeast(60)
    for (index in 0 until gestures) {
        if (index % 2 == 0) {
            device.swipe(centerX + travel, centerY, centerX - travel, centerY, 8)
        } else {
            pinchHorizontal(
                centerX = centerX,
                centerY = centerY,
                startSpan = travel * 2,
                endSpan = travel,
                steps = 8,
                durationMs = 250,
            )
        }
    }
    device.waitForIdle()
}

/** Switches from the terminal to Main Dashboard and back through the bottom navigation. */
fun MacrobenchmarkScope.switchWorkspaceAndBack() {
    val dashboardTab = device.wait(Until.findObject(By.descContains("Dashboard tab")), UI_TIMEOUT_MS)
        ?: error("FOT UI: Dashboard tab not found")
    dashboardTab.click()
    device.waitForIdle()
    // The "Main Dashboard" title sits under the status-bar region on phones (not exposed as a
    // visible UiAutomator node), so wait for a visible dashboard section label instead.
    waitForText("Needs attention")
    val workspaceTab = device.wait(Until.findObject(By.descContains("Workspace tab")), UI_TIMEOUT_MS)
        ?: error("FOT UI: Workspace tab not found")
    workspaceTab.click()
    waitForDescContains("Interactive chart")
    device.waitForIdle()
}

private fun MacrobenchmarkScope.pinchHorizontal(
    centerX: Int,
    centerY: Int,
    startSpan: Int,
    endSpan: Int,
    steps: Int,
    durationMs: Long,
) {
    val automation = uiAutomation
    val downTime = SystemClock.uptimeMillis()
    val pointer0 = MotionEvent.PointerProperties().apply {
        id = 0
        toolType = MotionEvent.TOOL_TYPE_FINGER
    }
    val pointer1 = MotionEvent.PointerProperties().apply {
        id = 1
        toolType = MotionEvent.TOOL_TYPE_FINGER
    }
    fun coords(x: Float) = MotionEvent.PointerCoords().apply {
        this.x = x
        y = centerY.toFloat()
        pressure = 1f
        size = 1f
    }
    fun inject(
        action: Int,
        eventTime: Long,
        pointers: Array<MotionEvent.PointerProperties>,
        coordinates: Array<MotionEvent.PointerCoords>,
    ) {
        val event = MotionEvent.obtain(
            downTime, eventTime, action, pointers.size, pointers, coordinates,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        try {
            automation.injectInputEvent(event, true)
        } finally {
            event.recycle()
        }
    }
    val startLeft = coords(centerX - startSpan / 2f)
    val startRight = coords(centerX + startSpan / 2f)
    inject(MotionEvent.ACTION_DOWN, downTime, arrayOf(pointer0), arrayOf(startLeft))
    inject(
        MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
        downTime + 10,
        arrayOf(pointer0, pointer1),
        arrayOf(startLeft, startRight),
    )
    for (step in 1..steps) {
        val span = startSpan + (endSpan - startSpan) * step / steps
        inject(
            MotionEvent.ACTION_MOVE,
            downTime + 10 + durationMs * step / steps,
            arrayOf(pointer0, pointer1),
            arrayOf(coords(centerX - span / 2f), coords(centerX + span / 2f)),
        )
    }
    val endLeft = coords(centerX - endSpan / 2f)
    val endRight = coords(centerX + endSpan / 2f)
    val endTime = downTime + 10 + durationMs + 10
    inject(
        MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
        endTime,
        arrayOf(pointer0, pointer1),
        arrayOf(endLeft, endRight),
    )
    inject(MotionEvent.ACTION_UP, endTime + 10, arrayOf(pointer0), arrayOf(endLeft))
}
