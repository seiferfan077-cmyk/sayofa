package com.sayofa.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wasted steps are the difference between a task that finishes in eight seconds and one that finishes in
 * twenty. These cases pin the two places where a step used to be thrown away for nothing.
 */
class BatchStepCostTest {

    @Test fun drawingStepsNeedNoFreshLook() {
        assertFalse(BatchPolicy.needsFreshLook("stroke", "stroke"))
        assertFalse(BatchPolicy.needsFreshLook("stroke", "circle"))
        assertFalse(BatchPolicy.needsFreshLook("circle", "circle"))
    }

    @Test fun finishingATypedFieldNeedsNoFreshLook() {
        assertFalse(BatchPolicy.needsFreshLook("type", "enter"))
        assertFalse(BatchPolicy.needsFreshLook("replace", "hide_keyboard"))
        assertFalse(BatchPolicy.needsFreshLook("type", "key"))
    }

    @Test fun everythingElseStillLooksFirst() {
        assertTrue(BatchPolicy.needsFreshLook("tap", "type"))
        assertTrue(BatchPolicy.needsFreshLook("type", "tap"))
        assertTrue(BatchPolicy.needsFreshLook("scroll", "tap"))
        assertTrue(BatchPolicy.needsFreshLook("enter", "type"))
    }

    @Test fun typingTwiceOnTheSameFieldIsOneBatch() {
        val first = Cmd(verb = "type", text = "hello ", ref = 4, raw = "type #4 hello ")
        val second = Cmd(verb = "type", text = "world", ref = 4, raw = "type #4 world")
        assertTrue(BatchPolicy.sameFieldTyping(first, second))
        // No reference on the second step means "whatever field is focused", which is still the same field.
        assertTrue(BatchPolicy.sameFieldTyping(first, Cmd(verb = "type", text = "world", raw = "type world")))
    }

    @Test fun typingIntoADifferentFieldIsNotTheSameBatch() {
        assertFalse(BatchPolicy.sameFieldTyping(Cmd(verb = "type", text = "a", ref = 4, raw = "type #4 a"), Cmd(verb = "type", text = "b", ref = 9, raw = "type #9 b")))
    }

    @Test fun typingThenTappingIsNotTyping() {
        assertFalse(BatchPolicy.sameFieldTyping(Cmd(verb = "type", text = "a", ref = 4, raw = "type #4 a"), Cmd(verb = "tap", ref = 4, raw = "tap #4")))
        assertFalse(BatchPolicy.sameFieldTyping(Cmd(verb = "tap", ref = 4, raw = "tap #4"), Cmd(verb = "type", text = "a", ref = 4, raw = "type #4 a")))
    }
}
