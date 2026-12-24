package com.zhaoyao.lightledger.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeDeleteGestureTest {
    private val reveal = 276f // 92dp @ 480dpi

    @Test fun leftDragMovesCardLeftIntoNegativeRange() {
        assertEquals(-120f, swipeDeleteDragOffset(0f, -120f, reveal), 0.01f)
        assertEquals(-reveal, swipeDeleteDragOffset(-200f, -200f, reveal), 0.01f)
    }

    @Test fun rightDragNeverMovesCardRight() {
        assertEquals(0f, swipeDeleteDragOffset(0f, 120f, reveal), 0.01f)
        assertEquals(-80f, swipeDeleteDragOffset(-200f, 120f, reveal), 0.01f)
    }

    @Test fun leftSwipePastThresholdOpens() {
        assertTrue(swipeDeleteShouldOpen(-reveal * 0.5f, 0f, reveal))
        assertTrue(swipeDeleteShouldOpen(-reveal * 0.1f, -700f, reveal))
    }

    @Test fun rightSwipeAndSmallLeftDragDoNotOpen() {
        assertFalse(swipeDeleteShouldOpen(0f, 800f, reveal))
        assertFalse(swipeDeleteShouldOpen(-reveal * 0.2f, 0f, reveal))
    }
}
