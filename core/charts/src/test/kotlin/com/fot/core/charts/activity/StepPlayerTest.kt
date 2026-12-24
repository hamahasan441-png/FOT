package com.fot.core.charts.activity

import com.fot.core.charts.ink.StepTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StepPlayerTest {
    private fun steps(n: Int) = List(n) { ActivityStep("E${it + 1}", ActivityKind.READ, "step ${it + 1}", StepState.DONE) }
    private fun work(n: Int, end: ActivityEnd? = null, id: String = "a") = ChartActivity(id, steps(n), end)

    /** Runs the player like the chart does: it looks again when [StepPlayer.nextIn] says so. */
    private fun play(player: StepPlayer, activity: ChartActivity, from: Long, farewell: Long): List<Pair<Long, StepPlayer.Shown?>> {
        val seen = ArrayList<Pair<Long, StepPlayer.Shown?>>()
        var now = from
        while (true) {
            val shown = player.show(activity, now, farewell)
            if (seen.isEmpty() || seen.last().second != shown) seen += now to shown
            now += player.nextIn(activity, now, farewell) ?: return seen
            assertTrue("the player ends", seen.size < 500)
        }
    }

    @Test
    fun everyStepIsShownOnceInItsOrderAndStays() {
        val player = StepPlayer()
        player.show(work(0), 0L)
        val seen = play(player, work(9), 10L, 500L)
        assertEquals((0..8).toList(), seen.map { it.second!!.index })
        seen.zipWithNext { a, b -> assertTrue("a step stays long enough to be read", b.first - a.first >= StepTime.HURRY_MS) }
        assertTrue("many waiting steps are shown faster", seen[8].first < 9 * StepTime.STAY_MS)
        assertNull("the last step stays until a new one comes", player.nextIn(work(9), seen.last().first, 500L))
    }

    @Test
    fun theLastStepsAreShownAlsoWhenTheWorkIsOverAndThenItSaysGoodbyeOnce() {
        val player = StepPlayer()
        player.show(work(1), 0L)
        val seen = play(player, work(3, ActivityEnd.DONE), 5_000L, 800L)
        assertEquals(listOf(1, 2, 2, null), seen.map { it.second?.index })
        assertEquals(listOf(false, false, true, null), seen.map { it.second?.farewell })
        assertEquals(800L, seen[3].first - seen[2].first)
        assertNull("it does not come back", player.show(work(3, ActivityEnd.DONE), 99_000L, 800L))
    }

    @Test
    fun theEndIsSaidAlsoWhenTheLastStepRanForMinutes() {
        val player = StepPlayer()
        player.show(work(2), 0L)
        val seen = play(player, work(2, ActivityEnd.DONE), 300_000L, 800L)
        assertEquals(listOf(300_000L to true, 300_800L to null), seen.map { it.first to it.second?.farewell })
    }

    @Test
    fun workThatEndedBeforeTheOwnerLookedIsNotPlayed() {
        val player = StepPlayer()
        assertNull(player.show(work(5, ActivityEnd.DONE), 0L, 800L))
        assertNull(player.nextIn(work(5, ActivityEnd.DONE), 0L, 800L))
    }

    @Test
    fun workThatGoesOnIsShownFromItsNewestStep() {
        val player = StepPlayer()
        assertEquals(6, player.show(work(7), 0L)!!.index)
        assertEquals("other work begins with its own newest step", 1, player.show(work(2, id = "b"), 10L)!!.index)
    }

    @Test
    fun aTaskThatWaitedForTheOwnerIsShownAgainWhenItGoesOn() {
        val player = StepPlayer()
        player.show(work(1), 0L)
        play(player, work(2, ActivityEnd.ASKS), 0L, 100L)
        assertNull(player.show(work(2, ActivityEnd.ASKS), 60_000L, 100L))
        assertEquals(1, player.show(work(2), 61_000L)!!.index)
        assertEquals(2, player.show(work(3), 63_000L)!!.index)
    }

    @Test
    fun withoutWorkThereIsNothingToShow() {
        assertNull(StepPlayer().show(null, 0L))
        assertNull("work that has not begun a step shows no step", StepPlayer().show(work(0), 0L)!!.step)
    }
}
