package com.sayofa.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Two numbers for one button make the model tap the wrong twin or waste a step; the tree keeps one. */
class ScreenDedupeTest {

    private data class Item(val role: String, val label: String, val box: String)

    private fun key(item: Item) = item.role + "|" + item.label + "|" + item.box

    @Test fun anExactRepeatIsKeptOnceAndTheOrderSurvives() {
        val items = listOf(
            Item("button", "Send", "0,0,100,50"),
            Item("button", "Send", "0,0,100,50"),
            Item("button", "Cancel", "0,60,100,110"),
        )
        val unique = UiTreePrioritizer.dedupe(items, ::key)
        assertEquals(2, unique.size)
        assertEquals("Cancel", unique[1].label)
    }

    @Test fun theSameLabelInADifferentPlaceIsStillTwoTargets() {
        val items = listOf(
            Item("button", "Send", "0,0,100,50"),
            Item("button", "Send", "0,600,100,650"),
        )
        assertEquals(2, UiTreePrioritizer.dedupe(items, ::key).size)
    }

    @Test fun aDifferentRoleInTheSameBoxIsKept() {
        val items = listOf(
            Item("button", "Send", "0,0,100,50"),
            Item("icon", "Send", "0,0,100,50"),
        )
        assertEquals(2, UiTreePrioritizer.dedupe(items, ::key).size)
    }

    @Test fun anEmptyTreeStaysEmpty() {
        assertTrue(UiTreePrioritizer.dedupe(emptyList<Item>(), ::key).isEmpty())
    }

    private data class Boxed(val label: String, val box: IntArray)

    @Test fun aTargetOutsideTheScreenIsNotOffered() {
        val items = listOf(
            Boxed("visible", intArrayOf(10, 10, 110, 60)),
            Boxed("off right", intArrayOf(2000, 10, 2100, 60)),
            Boxed("above", intArrayOf(10, -300, 110, -200)),
        )
        val kept = UiTreePrioritizer.onScreen(items, 1080, 2400) { it.box }
        assertEquals(1, kept.size)
        assertEquals("visible", kept[0].label)
    }

    @Test fun anEmptyBoxStaysBecauseItCarriesWords() {
        val items = listOf(Boxed("a label with no box", intArrayOf(0, 0, 0, 0)))
        assertEquals(1, UiTreePrioritizer.onScreen(items, 1080, 2400) { it.box }.size)
    }

    @Test fun anUnknownScreenSizeFiltersNothing() {
        val items = listOf(Boxed("x", intArrayOf(2000, 10, 2100, 60)))
        assertEquals(1, UiTreePrioritizer.onScreen(items, 0, 0) { it.box }.size)
    }
}
