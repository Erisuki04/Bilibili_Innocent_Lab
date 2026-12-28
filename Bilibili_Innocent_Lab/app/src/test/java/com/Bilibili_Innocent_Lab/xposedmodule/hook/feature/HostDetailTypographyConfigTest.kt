// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: AGPL-3.0-or-later

package com.Bilibili_Innocent_Lab.xposedmodule.hook.feature

import com.Bilibili_Innocent_Lab.xposedmodule.hook.hostui.background.HostBackgroundConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class HostDetailTypographyConfigTest {
    @Test
    fun detailTypographySettingsAreClampedToSupportedRanges() {
        val config = HostBackgroundConfig(
            detailTextSizePercent = 500,
            detailSpacingPercent = 1
        ).normalized()

        assertEquals(125, config.detailTextSizePercent)
        assertEquals(75, config.detailSpacingPercent)
    }

    @Test
    fun defaultDetailTypographyPreservesHostAppearance() {
        val config = HostBackgroundConfig().normalized()

        assertEquals(100, config.detailTextSizePercent)
        assertEquals(100, config.detailSpacingPercent)
    }
}
