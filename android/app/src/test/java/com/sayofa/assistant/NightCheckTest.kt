package com.sayofa.assistant

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Nothing happened last night" is the worst way to learn why nothing happened. The line must name the one thing
 * to fix, in the order that actually blocks a run, and say nothing when there is nothing to say.
 */
class NightCheckTest {

    private val fine = NightCheck.State(
        hasCloudKey = true,
        hasPlanner = true,
        batteryUnrestricted = true,
        waiting = 2,
        running = true,
        armed = true,
    )

    @Test fun everythingInPlaceSaysNothing() {
        assertNull(NightCheck.line(fine, arabic = true))
        assertNull(NightCheck.line(fine, arabic = false))
    }

    @Test fun noCloudKeyIsTheFirstThingSaid() {
        val line = NightCheck.line(fine.copy(hasCloudKey = false), arabic = true)
        assertTrue(line!!.contains("مفتاح المتصفح السحابي"))
    }

    @Test fun noAiKeyIsNamedNext() {
        val line = NightCheck.line(fine.copy(hasPlanner = false), arabic = true)
        assertTrue(line!!.contains("مفتاح مساعد"))
    }

    @Test fun waitingWithTheNightOffSaysSoAndHowToStart() {
        val line = NightCheck.line(fine.copy(running = false), arabic = true)
        assertTrue(line!!.contains("مستنية"))
        assertTrue(line.contains("ابدأ الليل"))
    }

    @Test fun batteryLimitsAreOnlyWorthMentioningWhenWorkIsWaiting() {
        val withWork = NightCheck.line(fine.copy(batteryUnrestricted = false), arabic = false)
        assertTrue(withWork!!.contains("battery"))
        val idle = NightCheck.line(fine.copy(batteryUnrestricted = false, waiting = 0, running = false), arabic = false)
        assertNull(idle)
    }

    @Test fun aFailureFromLastNightIsNotHidden() {
        val line = NightCheck.line(
            fine.copy(waiting = 0, running = false, lastFailure = "المزوّد رفض المفتاح (401)"),
            arabic = true,
        )
        assertTrue(line!!.contains("401"))
    }
}
