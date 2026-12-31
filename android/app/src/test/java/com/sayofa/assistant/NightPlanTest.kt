package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Whether to pick a night back up is the kind of decision that fails quietly: either it runs work the user never
 * asked for, or it leaves a queue waiting forever. These cases pin both sides.
 */
class NightPlanTest {

    private val ceiling = 12 * 60_000L
    private val grace = 5 * 60_000L

    private fun item(state: String, startedAt: Long = 0L, goal: String = "مهمة") =
        NightItem("n$goal", goal, state, addedAt = 1000L, startedAt = startedAt)

    @Test fun aTaskThatClaimsToRunForHoursIsALeftover() {
        val now = 100_000_000L
        val stale = item(NightItem.RUNNING, startedAt = now - ceiling - grace - 1000L)
        assertEquals(stale.id, NightPlan.staleRunning(listOf(stale), now, ceiling, grace)?.id)
    }

    @Test fun aTaskThatIsActuallyRunningIsNotTouched() {
        val now = 100_000_000L
        val live = item(NightItem.RUNNING, startedAt = now - 60_000L)
        assertNull(NightPlan.staleRunning(listOf(live), now, ceiling, grace))
    }

    @Test fun theNightDoesNotStartItselfWhenTheUserNeverAsked() {
        val items = listOf(item(NightItem.QUEUED))
        assertFalse(NightPlan.shouldRun(items, "key", armed = false, now = 10_000L, ceilingMs = ceiling, graceMs = grace))
    }

    @Test fun anArmedNightWithWorkAndAKeyGoes() {
        val items = listOf(item(NightItem.QUEUED))
        assertTrue(NightPlan.shouldRun(items, "key", armed = true, now = 10_000L, ceilingMs = ceiling, graceMs = grace))
    }

    @Test fun withoutAKeyNothingRuns() {
        val items = listOf(item(NightItem.QUEUED))
        assertFalse(NightPlan.shouldRun(items, "", armed = true, now = 10_000L, ceilingMs = ceiling, graceMs = grace))
        assertFalse(NightPlan.shouldRun(items, null, armed = true, now = 10_000L, ceilingMs = ceiling, graceMs = grace))
    }

    @Test fun withNothingWaitingThereIsNothingToResume() {
        val items = listOf(item(NightItem.DONE), item(NightItem.FAILED))
        assertFalse(NightPlan.shouldRun(items, "key", armed = true, now = 10_000L, ceilingMs = ceiling, graceMs = grace))
    }

    @Test fun aLiveRunIsNotStartedASecondTime() {
        val now = 100_000_000L
        val items = listOf(item(NightItem.RUNNING, startedAt = now - 30_000L), item(NightItem.QUEUED, goal = "تانية"))
        assertFalse(NightPlan.shouldRun(items, "key", armed = true, now = now, ceilingMs = ceiling, graceMs = grace))
    }

    @Test fun aLeftoverRunIsReplacedByAFreshStart() {
        val now = 100_000_000L
        val items = listOf(item(NightItem.RUNNING, startedAt = now - ceiling - grace - 1000L), item(NightItem.QUEUED, goal = "تانية"))
        assertTrue(NightPlan.shouldRun(items, "key", armed = true, now = now, ceilingMs = ceiling, graceMs = grace))
    }

    @Test fun aRefusedKeyEndsTheWholeNight() {
        assertTrue(NightPlan.rejectedKey(401))
        assertTrue(NightPlan.rejectedKey(403))
        assertFalse(NightPlan.rejectedKey(500))
        assertFalse(NightPlan.rejectedKey(429))
        assertFalse(NightPlan.rejectedKey(0))
    }

    @Test fun earlierTasksTonightAreContextForTheNextOne() {
        val done = NightItem("n1", "أرخص لابتوب", NightItem.DONE, addedAt = 1000L, endedAt = 2000L, result = "12 ألف من نون")
        val failed = NightItem("n2", "ميعاد التسليم", NightItem.FAILED, addedAt = 1000L, endedAt = 3000L, result = "الصفحة مش فتحت")
        val waiting = NightItem("n3", "قارن", NightItem.QUEUED, addedAt = 1000L)
        val block = NightPlan.carryOver(listOf(done, failed, waiting), arabic = true)
        assertTrue(block.contains("أرخص لابتوب"))
        assertTrue(block.contains("12 ألف من نون"))
        assertTrue(block.contains("الصفحة مش فتحت"))
        assertFalse(block.contains("قارن"))
        assertEquals("", NightPlan.carryOver(listOf(waiting), arabic = true))
    }

    @Test fun theCarryOverStaysSmall() {
        val many = (1..10).map {
            NightItem("n$it", "مهمة $it", NightItem.DONE, addedAt = 1000L, endedAt = 1000L + it, result = "نتيجة طويلة ".repeat(20))
        }
        val block = NightPlan.carryOver(many, arabic = true, limit = 3, chars = 400)
        assertTrue(block.length <= 400)
        assertEquals(3, block.lines().count { it.startsWith("- ") })
    }
}
