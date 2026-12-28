// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: AGPL-3.0-or-later

package com.Bilibili_Innocent_Lab.xposedmodule.hook.hostui.common

/**
 * Scroll-direction hysteresis for home chrome auto-hide.
 *
 * Positive dy means the feed moves upward (the user scrolls down), negative dy means
 * the user scrolls back toward the top. The policy deliberately emits only visibility
 * transitions, so callers never animate the same target on every scroll callback.
 */
internal class HostChromeAutoHidePolicy(
    private val hideThresholdPx: Int = 28,
    private val showThresholdPx: Int = 14
) {
    init {
        require(hideThresholdPx > 0)
        require(showThresholdPx > 0)
    }

    enum class Visibility { SHOWN, HIDDEN }

    var visibility: Visibility = Visibility.SHOWN
        private set

    private var accumulatedDy = 0

    /** Returns a new visibility only when a transition is required. */
    fun onScroll(dy: Int, atTop: Boolean = false): Visibility? {
        if (atTop) {
            accumulatedDy = 0
            return transitionTo(Visibility.SHOWN)
        }
        if (dy == 0) return null

        if ((accumulatedDy > 0 && dy < 0) || (accumulatedDy < 0 && dy > 0)) {
            accumulatedDy = 0
        }
        accumulatedDy = (accumulatedDy.toLong() + dy)
            .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()

        return when {
            visibility == Visibility.SHOWN && accumulatedDy >= hideThresholdPx -> {
                accumulatedDy = 0
                transitionTo(Visibility.HIDDEN)
            }
            visibility == Visibility.HIDDEN && accumulatedDy <= -showThresholdPx -> {
                accumulatedDy = 0
                transitionTo(Visibility.SHOWN)
            }
            else -> null
        }
    }

    fun reset() {
        accumulatedDy = 0
        visibility = Visibility.SHOWN
    }

    private fun transitionTo(target: Visibility): Visibility? {
        if (visibility == target) return null
        visibility = target
        return target
    }
}
