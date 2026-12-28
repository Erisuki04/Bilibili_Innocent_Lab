// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: AGPL-3.0-or-later

package com.Bilibili_Innocent_Lab.xposedmodule.hook.hostui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HostChromeAutoHidePolicyTest {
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
