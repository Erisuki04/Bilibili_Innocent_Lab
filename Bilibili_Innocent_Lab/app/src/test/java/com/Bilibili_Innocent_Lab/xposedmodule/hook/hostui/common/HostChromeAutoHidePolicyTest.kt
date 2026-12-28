// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: AGPL-3.0-or-later

package com.Bilibili_Innocent_Lab.xposedmodule.hook.hostui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HostChromeAutoHidePolicyTest {
    @Test
    fun `abs list movement within the same row follows child offset`() {
        assertEquals(24, estimateAbsListScrollDelta(3, -12, 80, 3, -36, 80))
        assertEquals(-24, estimateAbsListScrollDelta(3, -36, 80, 3, -12, 80))
    }

    @Test
    fun `abs list movement across rows preserves direction and approximate distance`() {
        assertEquals(30, estimateAbsListScrollDelta(3, -80, 100, 4, -10, 100))
        assertEquals(-30, estimateAbsListScrollDelta(4, -10, 100, 3, -80, 100))
    }

    @Test
    fun `abs list movement clamps large row jumps safely`() {
        assertEquals(Int.MAX_VALUE, estimateAbsListScrollDelta(0, 0, Int.MAX_VALUE, Int.MAX_VALUE, 0, 1))
        assertEquals(Int.MIN_VALUE, estimateAbsListScrollDelta(Int.MAX_VALUE, 0, Int.MAX_VALUE, 0, 0, 1))
    }
    @Test
    fun `downward feed movement hides only after threshold`() {
        val policy = HostChromeAutoHidePolicy(hideThresholdPx = 28)
        assertNull(policy.onScroll(8))
        assertNull(policy.onScroll(10))
        assertEquals(HostChromeAutoHidePolicy.Visibility.HIDDEN, policy.onScroll(10))
        assertEquals(HostChromeAutoHidePolicy.Visibility.HIDDEN, policy.visibility)
    }

    @Test
    fun `upward movement restores after a smaller threshold`() {
        val policy = HostChromeAutoHidePolicy(hideThresholdPx = 20, showThresholdPx = 12)
        assertEquals(HostChromeAutoHidePolicy.Visibility.HIDDEN, policy.onScroll(20))
        assertNull(policy.onScroll(-5))
        assertEquals(HostChromeAutoHidePolicy.Visibility.SHOWN, policy.onScroll(-7))
    }

    @Test
    fun `direction reversal discards previous partial movement`() {
        val policy = HostChromeAutoHidePolicy(hideThresholdPx = 24, showThresholdPx = 12)
        assertNull(policy.onScroll(18))
        assertNull(policy.onScroll(-10))
        assertNull(policy.onScroll(10))
        assertNull(policy.onScroll(10))
        assertEquals(HostChromeAutoHidePolicy.Visibility.HIDDEN, policy.onScroll(4))
    }

    @Test
    fun `reaching list top always restores chrome immediately`() {
        val policy = HostChromeAutoHidePolicy()
        assertEquals(HostChromeAutoHidePolicy.Visibility.HIDDEN, policy.onScroll(28))
        assertEquals(HostChromeAutoHidePolicy.Visibility.SHOWN, policy.onScroll(0, atTop = true))
        assertNull(policy.onScroll(0, atTop = true))
    }

    @Test
    fun `zero movement and reset do not emit spurious transitions`() {
        val policy = HostChromeAutoHidePolicy()
        assertNull(policy.onScroll(0))
        assertEquals(HostChromeAutoHidePolicy.Visibility.HIDDEN, policy.onScroll(28))
        policy.reset()
        assertEquals(HostChromeAutoHidePolicy.Visibility.SHOWN, policy.visibility)
        assertNull(policy.onScroll(0))
    }
}
