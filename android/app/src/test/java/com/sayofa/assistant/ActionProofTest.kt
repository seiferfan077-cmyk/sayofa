package com.sayofa.assistant

import org.junit.Assert.assertTrue
import org.junit.Test

class ActionProofTest {
    @Test fun aVisibleChangeIsTheProof() {
        val line = ActionProof.line("tap", ok = true, changed = true, diff = "opened chat, 2 elements changed")
        assertTrue(line.startsWith("proof:"))
        assertTrue(line.contains("opened chat"))
    }

    @Test fun noChangeSaysNotSureAndNamesTheGap() {
        val line = ActionProof.line("tap", ok = true, changed = false, diff = "")
        assertTrue(line.startsWith("not sure:"))
        assertTrue(line.contains("tap"))
        assertTrue(line.contains("whether the tap registered"))
    }

    @Test fun aFailedSendNamesTheSendGap() {
        val line = ActionProof.line("whatsapp", ok = false, changed = false, diff = "")
        assertTrue(line.contains("reported failure"))
        assertTrue(line.contains("whether the message was sent"))
    }

    @Test fun aChangeWithoutDetailStillCounts() {
        assertTrue(ActionProof.line("type", ok = true, changed = true, diff = "").contains("the screen changed"))
    }
}
