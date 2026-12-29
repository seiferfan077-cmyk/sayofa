package com.sayofa.assistant

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SayofaProtocolTest {

    @Test
    fun gestureReplay() {
        fun cmd(name: String) = JSONObject().put("type", "computer.$name")
        fun move(y: Number) = cmd("move").put("x", 360).put("y", y)
        val drag = cmd("drag").put("button", "left")
        val release = cmd("release")
        val scroll = cmd("scroll").put("dy", -20)
        fun replay(vararg steps: JSONObject, dt: Double = 0.0): SayofaAction {
            val cursor = SayofaCursor(720, 1280)
            steps.dropLast(1).forEach { cursor.decode(it, 1.0) }
            return (cursor.decode(steps.last(), 1.0 + dt) as SayofaCommand.Action).action
        }
        fun stroke(a: Double, b: Double, vararg steps: JSONObject, dt: Double = 0.0) {
            val result = replay(*steps, dt = dt) as SayofaAction.Drag
            assertEquals(a, result.from.y, 0.001)
            assertEquals(b, result.to.y, 0.001)
        }
        stroke(0.85, 0.15, scroll)
        stroke(0.53, 0.12, move(512), scroll)
        stroke(0.85, 0.15, move(512), scroll, dt = 2.1)
        stroke(0.2, 0.2, move(256), cmd("scroll").put("dx", -20))
        stroke(0.453125, 0.546875, move(640), cmd("scroll").put("dy", 120))
        stroke(0.84, 0.12, move(915.2), drag, move(293.12), release, dt = 0.05)
        stroke(0.715, 0.229, move(915.2), drag, move(293.12), release, dt = 0.5)
        val point = SayofaPoint(0.5, 0.25)
        assertEquals(SayofaAction.Hold(point, 1.6), replay(move(320), drag, release, dt = 1.6))
        assertEquals(SayofaAction.Hold(point, 1.0), replay(cmd("hold").put("x", 360).put("y", 320), release, dt = 1.0))
        org.junit.Assert.assertThrows(SayofaCursorException::class.java) { replay(move(320), drag, release, dt = 7.0) }
        org.junit.Assert.assertThrows(SayofaCursorException::class.java) { replay(cmd("click").put("x", 720).put("y", 300)) }

        // Short, diagonal, and bottom-edge drags stay precise and never collapse to zero length.
        stroke(0.6, 0.4, move(768), drag, move(512), release, dt = 0.05)
        stroke(0.715, 0.229, cmd("move").put("x", 288).put("y", 915.2), drag, cmd("move").put("x", 432).put("y", 293.12), release, dt = 0.05)
        stroke(0.955, 0.94, move(1254.4), drag, move(1203.2), release, dt = 0.1)
        val horizEdge = replay(
            cmd("move").put("x", 216).put("y", 1254.4), drag,
            cmd("move").put("x", 504).put("y", 1254.4), release, dt = 0.1,
        ) as SayofaAction.Drag
        assertTrue(horizEdge.phoneGesture!!.valid)
        assertEquals(0.955, horizEdge.from.y, 0.001)
        assertEquals(0.955, horizEdge.to.y, 0.001)

        // A hold discarded by reset must never turn into a tap on a later release.
        val split = SayofaCursor(720, 1280)
        split.decode(move(320), 1.0)
        split.decode(drag, 1.05)
        split.reset()
        org.junit.Assert.assertThrows(SayofaCursorException::class.java) { split.decode(release, 2.0) }
    }

    @Test
    fun foregroundAndScrollGuard() {
        val gate = StableForeground()
        assertFalse(gate.sample("a", 1.0))
        assertFalse(gate.sample("a", 1.2))
        assertFalse(gate.sample("b", 1.3))
        assertFalse(gate.sample("b", 1.5))
        assertTrue(gate.sample("b", 1.6))
        assertFalse(gate.sample("b", 2.0))
        assertFalse(gate.sample(null, 2.2))
        val a = JSONObject().put("type", "computer.scroll").put("dy", 4)
        assertTrue(ScrollSequence.continues(a, a))
        assertFalse(ScrollSequence.continues(a, null))
        assertFalse(ScrollSequence.continues(a, JSONObject().put("type", "computer.scroll").put("dy", -2)))
        assertFalse(ScrollSequence.continues(a, JSONObject().put("type", "computer.click").put("dy", 4)))
    }

    @Test
    fun clickMoveAndBounds() {
        val cursor = SayofaCursor(720, 1280)
        val cmd = cursor.decode(JSONObject("""{"type":"computer.click","x":360,"y":640}"""), 1.0)
        val tap = (cmd as SayofaCommand.Action).action as SayofaAction.Tap
        assertEquals(0.5, tap.point.x, 0.001)
        assertEquals(0.5, tap.point.y, 0.001)

        val move = cursor.decode(
            JSONObject("""{"type":"computer.move","x":{"relative":72},"y":{"relative":-128}}"""),
            1.1,
        )
        assertEquals(SayofaCommand.Position, move)
        assertEquals(0.6, cursor.point!!.x, 0.001)
        assertEquals(0.4, cursor.point!!.y, 0.001)

        var threw = false
        try {
            cursor.decode(JSONObject("""{"type":"computer.click","x":720,"y":10}"""), 1.2)
        } catch (e: SayofaCursorException) {
            threw = e.kind == SayofaCursorException.Kind.BOUNDS
        }
        assertTrue(threw)
    }

    @Test
    fun openAppAndReservedTokens() {
        val cursor = SayofaCursor(720, 1280)
        val open = cursor.decode(JSONObject("""{"type":"computer.text","text":"[[sayofa:open:Calculator]]"}"""), 1.0)
        assertEquals(SayofaCommand.Action(SayofaAction.Open("Calculator")), open)

        val plain = cursor.decode(JSONObject("""{"type":"computer.text","text":"hello world"}"""), 1.1)
        assertEquals(SayofaCommand.Action(SayofaAction.Type("hello world")), plain)

        var rejectedBundle = false
        try {
            cursor.decode(JSONObject("""{"type":"computer.text","text":"[[sayofa:open:com.android.settings]]"}"""), 1.2)
        } catch (_: SayofaCursorException) {
            rejectedBundle = true
        }
        assertTrue(rejectedBundle)

        assertTrue(SayofaLaunchName.reserved("[[sayofa:broken"))
    }

    @Test
    fun scrollAndHotkeys() {
        val cursor = SayofaCursor(720, 1280)
        val scroll = cursor.decode(JSONObject("""{"type":"computer.scroll","dy":-8}"""), 1.0)
        val drag = (scroll as SayofaCommand.Action).action as SayofaAction.Drag
        assertTrue(drag.from.y > drag.to.y)
        assertEquals(0.16, drag.durationSec, 0.001)

        assertEquals(SayofaCommand.Action(SayofaAction.Home), cursor.decode(JSONObject("""{"type":"computer.press","key":"home"}"""), 1.1))
        assertEquals(SayofaCommand.Action(SayofaAction.Switcher), cursor.decode(JSONObject("""{"type":"computer.hotkey","name":"app_switcher"}"""), 1.2))
        assertEquals(SayofaCommand.Action(SayofaAction.Key("enter")), cursor.decode(JSONObject("""{"type":"computer.press","key":"Return"}"""), 1.3))
        assertEquals(SayofaCommand.Action(SayofaAction.Key("backspace")), cursor.decode(JSONObject("""{"type":"computer.press","key":"Backspace"}"""), 1.4))
    }

    @Test
    fun replyConfirmCallLineAndTrouble() {
        val body = JSONObject("""{"ink":{"tool":"text1","text":"[help] Which contact should I message?"}}""")
        val text = SayofaReply.text(body)!!
        assertEquals("Which contact should I message?", text)
        assertEquals(SayofaReply.Kind.QUESTION, SayofaReply.kind(body, text))

        val line = SayofaCallLine()
        line.said(question = true)
        assertFalse(line.mayHangUp())
        assertFalse(line.mayHangUp())
        assertTrue(line.mayHangUp())

        val ask = SayofaConfirmRequest.parse(JSONObject("""{"title":"Pay $12.99","message":"Confirm order"}"""))
        assertEquals("Pay $12.99. Confirm order", ask.text)

        val usage = SayofaTrouble.parse(JSONObject("""{"error":{"code":"usage_limit_reached"}}"""))
        assertEquals(SayofaTrouble.Kind.USAGE, usage.kind)
        assertTrue(usage.ends)
        assertFalse(usage.mayRejoin)

        val access = SayofaTrouble.parse(JSONObject(), status = 403)
        assertEquals(SayofaTrouble.Kind.ACCESS, access.kind)
        assertFalse(access.mayRejoin)

        val backlog = SayofaTrouble.parse(JSONObject("""{"error":{"message":"awaiting results"}}"""))
        assertEquals(SayofaTrouble.Kind.BACKLOG, backlog.kind)
        assertFalse(backlog.ends)
        assertTrue(backlog.mayRejoin)
    }

    @Test
    fun freshViewAndInstructions() {
        val view = SayofaFreshView()
        assertFalse(view.admits(10.0))
        assertTrue(view.update(1L, after = 5.0))
        view.presented(1L, captured = 4.9, now = 5.1)
        assertFalse(view.shown)
        view.presented(1L, captured = 5.2, now = 5.3)
        assertTrue(view.shown)
        assertFalse(view.admits(5.2))
        assertTrue(view.admits(5.3))

        val prompt = SayofaInstructions.build(720, 1280, earlier = "Done", aloud = true, languageMode = "ar")
        assertTrue(prompt.contains("[[sayofa:open:App Name]]"))
        assertTrue(prompt.contains("Arabic"))
        assertTrue(prompt.contains("Done"))
        val shot = SayofaCursor(720, 1280).decode(JSONObject("""{"type":"computer.hotkey","keys":["screenshot"]}"""), 1.0)
        assertEquals(SayofaCommand.Action(SayofaAction.Screenshot), shot)
    }

    @Test
    fun quietSessionEnds() {
        assertFalse(SayofaQuiet.isOver(119.0, 119.0))
        assertTrue(SayofaQuiet.isOver(120.0, 120.0))
        assertFalse(SayofaQuiet.isOver(125.0, 3.0))
        assertTrue(SayofaQuiet.isOver(130.0, 10.0))

        fun tone(level: Int) = ByteArray(960) { i ->
            val s = if ((i / 2) % 2 == 0) level else -level
            (if (i % 2 == 0) s else s shr 8).toByte()
        }
        assertFalse(SayofaQuiet.isLoud(ByteArray(0)))
        assertFalse(SayofaQuiet.isLoud(tone(120)))
        assertTrue(SayofaQuiet.isLoud(tone(3000)))
    }
}
