package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One place decides where a task runs. A wrong answer here sends a phone task to a browser or the other way round,
 * which the user sees immediately as Sayofa doing the wrong thing.
 */
class OrchestratorTest {

    @Test fun aPhoneTaskStaysOnThePhone() {
        assertEquals(TaskEnvironment.PHONE, Orchestrator.chooseEnvironment("افتح واتساب وابعت رسالة لأمي", hasCloudKey = true))
        assertEquals(TaskEnvironment.PHONE, Orchestrator.chooseEnvironment("open settings and turn on wifi", hasCloudKey = false))
    }

    @Test fun anOnlineTaskGoesToABrowser() {
        assertEquals(TaskEnvironment.WEB_LOCAL, Orchestrator.chooseEnvironment("ابحث عن أرخص لابتوب في مصر", hasCloudKey = false))
        assertEquals(TaskEnvironment.WEB_CLOUD, Orchestrator.chooseEnvironment("ابحث عن أرخص لابتوب في مصر", hasCloudKey = true))
        assertEquals(TaskEnvironment.WEB_LOCAL, Orchestrator.chooseEnvironment("compare prices for a phone online", hasCloudKey = false))
    }

    @Test fun anAppTaskThatMentionsSearchingStaysOnThePhone() {
        // "افتح يوتيوب وابحث" is the phone agent's job even though "search" sounds like the web.
        assertEquals(TaskEnvironment.PHONE, Orchestrator.chooseEnvironment("افتح يوتيوب وابحث عن فيديو", hasCloudKey = true))
        assertEquals(TaskEnvironment.PHONE, Orchestrator.chooseEnvironment("open youtube and search for a video", hasCloudKey = true))
    }

    @Test fun bankingIsRefusedWhateverTheEnvironment() {
        val plan = Orchestrator.plan("حوّل فلوس من البنك", hasCloudKey = true, arabic = true)
        assertFalse(plan.allowed)
        assertTrue(plan.refusal.isNotEmpty())
        assertTrue(plan.phases.isEmpty())
    }

    @Test fun aNormalPlanCarriesItsReasonAndPhases() {
        val plan = Orchestrator.plan("ابحث عن أرخص لابتوب", hasCloudKey = false, arabic = true)
        assertTrue(plan.allowed)
        assertEquals(TaskEnvironment.WEB_LOCAL, plan.environment)
        assertTrue(plan.phases.isNotEmpty())
        assertTrue(plan.summary().startsWith("web-local"))
    }

    @Test fun thePhasesAreInTheUsersLanguage() {
        assertTrue(Orchestrator.phases(TaskEnvironment.PHONE, arabic = true).first().contains("أ"))
        assertEquals("understand", Orchestrator.phases(TaskEnvironment.PHONE, arabic = false).first())
    }

    @Test fun aFailureRetriesTwiceBeforeGivingUp() {
        assertEquals(Replan.RETRY_SAME, Orchestrator.afterFailure(TaskEnvironment.PHONE, attempts = 0, otherBrowserAvailable = false))
        assertEquals(Replan.RETRY_SAME, Orchestrator.afterFailure(TaskEnvironment.PHONE, attempts = 1, otherBrowserAvailable = false))
        assertEquals(Replan.STOP, Orchestrator.afterFailure(TaskEnvironment.PHONE, attempts = 2, otherBrowserAvailable = false))
        assertEquals(Replan.STOP, Orchestrator.afterFailure(TaskEnvironment.PHONE, attempts = 5, otherBrowserAvailable = false))
    }

    @Test fun aBrowserFailureCanMoveToTheOtherBrowser() {
        assertEquals(Replan.SWITCH_ENVIRONMENT, Orchestrator.afterFailure(TaskEnvironment.WEB_LOCAL, attempts = 2, otherBrowserAvailable = true))
        assertEquals(TaskEnvironment.WEB_CLOUD, Orchestrator.alternativeTo(TaskEnvironment.WEB_LOCAL, hasCloudKey = true))
        assertEquals(TaskEnvironment.WEB_LOCAL, Orchestrator.alternativeTo(TaskEnvironment.WEB_CLOUD, hasCloudKey = true))
        assertNull(Orchestrator.alternativeTo(TaskEnvironment.WEB_LOCAL, hasCloudKey = false))
        assertNull(Orchestrator.alternativeTo(TaskEnvironment.PHONE, hasCloudKey = true))
    }
}
