package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The thinking the agent keeps: the plan line, the why line, and the cleaning around them. */
class ThinkFormatTest {

    @Test fun thePlanLineIsOneLineAndStartsWithTheEgyptianWord() {
        val line = ThinkFormat.planLine("أول حاجة افتح يوتيوب\nوبعدين اكتب الاسم")
        assertTrue(line.startsWith("الخطة: "))
        assertTrue(!line.contains('\n'))
    }

    @Test fun theWhyLineSaysWhyInOneLine() {
        assertTrue(ThinkFormat.whyLine("لأن الزرار ده هو الوحيد اللي بيفتح الشات").startsWith("ليه: "))
    }

    @Test fun longReasonIsClippedButKept() {
        val line = ThinkFormat.cleanReason("س".repeat(500))
        assertEquals(200, line.length)
    }

    @Test fun theTraceKeepsItsPlanAndReasons() {
        val trace = ThinkTrace("t1", "افتح يوتيوب", plan = "افتح واكتب", reasons = listOf("أ", "ب"))
        val back = ThinkTrace.fromJson(trace.toJson())
        assertEquals("افتح ياكتب".replace("يا", "وا"), back.plan)
        assertEquals(listOf("أ", "ب"), back.reasons)
    }
}
