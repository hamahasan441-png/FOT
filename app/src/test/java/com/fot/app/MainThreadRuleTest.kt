package com.fot.app

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.ConcurrentHashMap

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MainThreadRuleTest {
    @get:Rule val rule = mainThreadRule()

    @Test fun `an effect goes on and draws on the thread of the screen after work on another one`() {
        val worked = ConcurrentHashMap.newKeySet<Thread>()
        val after = ConcurrentHashMap.newKeySet<Thread>()
        val drawn = ConcurrentHashMap.newKeySet<Thread>()
        var rounds = 0
        rule.setContent {
            var n by remember { mutableIntStateOf(0) }
            drawn += Thread.currentThread()
            BasicText("$n")
            LaunchedEffect(n) {
                withContext(Dispatchers.IO) { Thread.sleep(2); worked += Thread.currentThread() }
                after += Thread.currentThread()
                rounds = n
                if (n < ROUNDS) n++
            }
        }
        rule.waitUntil(20_000) { rounds == ROUNDS }
        val main = rule.runOnUiThread { Thread.currentThread() }
        assertEquals(setOf(main), after.toSet())
        assertEquals(setOf(main), drawn.toSet())
        assertNotEquals(setOf(main), worked.toSet())
    }

    private companion object { const val ROUNDS = 50 }
}
