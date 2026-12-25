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
private const val FIRST_START_MS = 3_000L

fun MacrobenchmarkScope.waitForDescContains(desc: String, timeoutMs: Long = UI_TIMEOUT_MS): UiObject2 =
    device.wait(Until.findObject(By.descContains(desc)), timeoutMs)
        ?: error("FOT UI: description not found: $desc")

/** Starts the app from the launcher and waits until the terminal chart is on screen. */
fun MacrobenchmarkScope.launchTerminal() {
    pressHome()
    startActivityAndWait()
    device.waitForIdle()
    chooseDemo()
    waitForDescContains("Interactive chart")
}

/** A new phone asks for a market first. The measurements need no network, so they take the made-up prices. */
fun MacrobenchmarkScope.chooseDemo() {
    device.wait(Until.findObject(By.res(Tags.DEMO)), FIRST_START_MS)?.click()
}

/** For measurements of the start itself: the question for a market is answered before the first one. */
fun MacrobenchmarkScope.answerFirstStart(iteration: Int?) {
    pressHome()
    if ((iteration ?: 0) > 0) return
    startActivityAndWait()
    chooseDemo()
    waitForDescContains("Interactive chart")
    pressHome()
}

/**
 * Test tags of the app, which it shows as resource IDs. `JourneyTagsTest` of the app walks through the same screens and
 * fails when one of them is gone, because no build runs these journeys without a device.
 */
object Tags {
    const val DEMO = "first_market_demo"
    const val CHART = "bottom_nav_chart"
    const val RESEARCH = "bottom_nav_research"
    const val SECTIONS = "quant_section_menu"
    const val BACKTEST_LAB = "quant_dest_backtest_lab"
    const val BACKTEST_CONTENT = "quant_content_backtest_lab"
    const val RUN_BACKTEST = "quant_action_run_backtest"
    const val MESSAGE = "quant_message"
}

fun MacrobenchmarkScope.waitForTag(tag: String, timeoutMs: Long = UI_TIMEOUT_MS): UiObject2 =
    device.wait(Until.findObject(By.res(tag)), timeoutMs) ?: error("FOT UI: tag not found: $tag")

/** Opens Research and its Backtest Lab section. */
fun MacrobenchmarkScope.openBacktestLab() {
    waitForTag(Tags.RESEARCH).click()
    waitForTag(Tags.SECTIONS).click()
    waitForTag(Tags.BACKTEST_LAB).click()
    waitForTag(Tags.BACKTEST_CONTENT)
    device.waitForIdle()
}

/** Runs the Backtest Lab. The app opens the chart by itself when research starts, and the result stands in Research. */
fun MacrobenchmarkScope.runBacktestLabToResult() {
    waitForTag(Tags.RUN_BACKTEST).click()
    waitForDescContains("Interactive chart")
    waitForTag(Tags.RESEARCH).click()
    device.wait(Until.findObject(By.res(Tags.MESSAGE).textContains("Backtest Lab run")), RUN_TIMEOUT_MS)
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

/** Goes from the chart to Research and back through the bottom navigation. */
fun MacrobenchmarkScope.switchWorkspaceAndBack() {
    waitForTag(Tags.RESEARCH).click()
    waitForTag(Tags.SECTIONS)
    device.waitForIdle()
    openChart()
}

fun MacrobenchmarkScope.openChart() {
    waitForTag(Tags.CHART).click()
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
