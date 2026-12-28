// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: AGPL-3.0-or-later

package com.Bilibili_Innocent_Lab.xposedmodule.hook.hostui.cards

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostVideoCardStyleSpecTest {
    @Test
    fun `size percent is clamped to supported range`() {
        assertEquals(80, HostVideoCardStyleSpec.normalizeSizePercent(0))
        assertEquals(80, HostVideoCardStyleSpec.normalizeSizePercent(80))
        assertEquals(85, HostVideoCardStyleSpec.normalizeSizePercent(85))
        assertEquals(100, HostVideoCardStyleSpec.normalizeSizePercent(100))
        assertEquals(100, HostVideoCardStyleSpec.normalizeSizePercent(120))
    }

    @Test
    fun `horizontal inset is half of the removed card width on each side`() {
        assertEquals(100, HostVideoCardStyleSpec.horizontalInset(1_000, 80))
        assertEquals(75, HostVideoCardStyleSpec.horizontalInset(1_000, 85))
        assertEquals(50, HostVideoCardStyleSpec.horizontalInset(1_000, 90))
        assertEquals(5, HostVideoCardStyleSpec.horizontalInset(1_000, 99))
        assertEquals(0, HostVideoCardStyleSpec.horizontalInset(1_000, 100))
    }

    @Test
    fun `horizontal inset safely handles invalid dimensions and out of range values`() {
        assertEquals(0, HostVideoCardStyleSpec.horizontalInset(0, 80))
        assertEquals(0, HostVideoCardStyleSpec.horizontalInset(-1, 80))
        assertEquals(100, HostVideoCardStyleSpec.horizontalInset(1_000, 50))
        assertEquals(0, HostVideoCardStyleSpec.horizontalInset(1_000, 101))
    }

    @Test
    fun `cover radius uses default or configured radius and never exceeds half the short side`() {
        assertEquals(12f, HostVideoCardStyleSpec.coverRadius(100, 60), 0.001f)
        assertEquals(30f, HostVideoCardStyleSpec.coverRadius(100, 60, radiusDp = 40), 0.001f)
        assertEquals(20f, HostVideoCardStyleSpec.coverRadius(100, 60, radiusDp = 40, density = 0.5f), 0.001f)
        assertEquals(0f, HostVideoCardStyleSpec.coverRadius(100, -1), 0.001f)
    }

    @Test
    fun `card radius uses configured radius or default and is bounded by card dimensions`() {
        assertEquals(16f, HostVideoCardStyleSpec.cardRadius(100, 60, -1, 1f), 0.001f)
        assertEquals(30f, HostVideoCardStyleSpec.cardRadius(100, 60, 40, 1f), 0.001f)
        assertEquals(15f, HostVideoCardStyleSpec.cardRadius(100, 30, 40, 1f), 0.001f)
    }

    @Test
    fun `geometry changes only when size or radius changes`() {
        val geometry = HostVideoCardGeometry()
        assertTrue(geometry.update(100, 60, 12f))
        assertFalse(geometry.update(100, 60, 12f))
        assertTrue(geometry.update(120, 60, 12f))
        assertTrue(geometry.update(120, 60, 16f))
        assertEquals(16f, geometry.radius, 0.001f)
    }
}
