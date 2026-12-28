package com.Bilibili_Innocent_Lab.xposedmodule.hook.feature

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MinePageMotionPolicyTest {
    @Test
    fun `only a newly visible mine page enters`() {
        assertTrue(MinePageMotionPolicy.shouldEnter(true, true, false))
        assertFalse(MinePageMotionPolicy.shouldEnter(false, true, false))
        assertFalse(MinePageMotionPolicy.shouldEnter(true, false, false))
        assertFalse(MinePageMotionPolicy.shouldEnter(true, true, true))
    }

    @Test
    fun `entry remains short and subtle`() {
        assertEquals(280L, MinePageMotionPolicy.DURATION_MS)
        assertEquals(18f, MinePageMotionPolicy.ENTER_OFFSET_DP, 0f)
        assertEquals(0.94f, MinePageMotionPolicy.ENTER_ALPHA, 0f)
        assertEquals(0.985f, MinePageMotionPolicy.ENTER_SCALE, 0f)
    }
}
