package com.meenbeese.chronos.debug

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugEntryGestureTest {
    @Test fun onlyTheFifthTapOpensTestModeEachTime() {
        val gesture = DebugEntryGesture()
        repeat(2) {
            repeat(4) { assertFalse(gesture.tap()) }
            assertTrue(gesture.tap())
        }
    }
}
