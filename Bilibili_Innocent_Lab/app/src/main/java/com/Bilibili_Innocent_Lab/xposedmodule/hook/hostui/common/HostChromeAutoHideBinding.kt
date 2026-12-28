// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: AGPL-3.0-or-later

package com.Bilibili_Innocent_Lab.xposedmodule.hook.hostui.common

import android.os.Looper
import android.view.View
import android.view.ViewTreeObserver
import android.widget.AbsListView
import android.widget.ScrollView
import androidx.recyclerview.widget.RecyclerView
import com.Bilibili_Innocent_Lab.xposedmodule.hook.modern.ModernHookLog
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Estimate AbsListView movement from its first visible row and child offset.
 * Row-height estimation is used only when crossing item boundaries; the policy needs
 * a stable direction and approximate pixel distance for its small hysteresis threshold.
 */
internal fun estimateAbsListScrollDelta(
    previousItem: Int,
    previousTop: Int,
    previousHeight: Int,
    currentItem: Int,
    currentTop: Int,
    currentHeight: Int
): Int {
    val itemDelta = currentItem - previousItem
    if (itemDelta == 0) return previousTop - currentTop
    val rowHeight = maxOf(1, previousHeight, currentHeight)
    return (itemDelta.toLong() * rowHeight + previousTop - currentTop)
        .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
}

/**
 * Binds the scroll policy to the actual legacy home chrome views.
 *
 * The registry is keyed by the activity decor root so top and bottom bars, which are
 * discovered by separate installers, share one hysteresis state. Both keys and targets
 * are weakly held: a destroyed home page must not be retained by the hook process.
 *
 * Scroll sources are observed without replacing listeners owned by the host app.
 */
internal object HostChromeAutoHideBinding {
    private const val ANIMATION_DURATION_MS = 180L

    private data class Target(
        val view: WeakReference<View>,
        val direction: Float,
        val baseTranslationY: Float,
        val baseAlpha: Float
    ) {
        fun distance(): Float {
            val target = view.get() ?: return 0f
            return target.height.takeIf { it > 0 }?.toFloat()
                ?: target.measuredHeight.takeIf { it > 0 }?.toFloat()
                ?: 1f
        }
    }

    private class State {
        val policy = HostChromeAutoHidePolicy()
        var topBar: Target? = null
        var searchRow: Target? = null
        var bottomBar: Target? = null
        var scrollSource: WeakReference<View>? = null
        var scrollListener: RecyclerView.OnScrollListener? = null
        var absListPreDrawObserver: WeakReference<ViewTreeObserver>? = null
        var absListPreDrawListener: ViewTreeObserver.OnPreDrawListener? = null
        var lastAbsFirstVisibleItem: Int? = null
        var lastAbsFirstChildTop: Int = 0
        var lastAbsFirstChildHeight: Int = 0
        var scrollObserver: WeakReference<ViewTreeObserver>? = null
        var scrollChangedListener: ViewTreeObserver.OnScrollChangedListener? = null
        var lastScrollY: Int = 0
        var composeScrollEnabled: Boolean = false
        var composeScrollRemainder: Float = 0f
    }

    private val states = WeakHashMap<View, State>()

    @Synchronized
    fun attachTop(root: View, topBar: View, searchRow: View? = null) {
        val state = stateFor(root)
        state.composeScrollEnabled = true
        val nextSearch = searchRow?.takeUnless { isDescendantOf(it, topBar) }
        state.topBar?.takeIf { it.view.get() !== topBar }?.let(::show)
        state.searchRow?.takeIf { it.view.get() !== nextSearch }?.let(::show)
        state.topBar = target(topBar, direction = -1f)
        // A child already moves with its parent. Registering it separately would double
        // its translation and make the search row drift away from the tab dock.
        state.searchRow = nextSearch?.let { target(it, direction = -1f) }
        ModernHookLog.info("[BIL] chrome-auto-hide: top attached=${topBar.javaClass.name} search=${nextSearch?.javaClass?.name ?: "none"}")
    }

    /**
     * Register one concrete RecyclerView listener per live list. RecyclerView's listener API
     * is an abstract class, not a Java proxy interface; keep the real listener instance so
     * RecyclerView can dispatch without reflection or per-scroll allocations.
     */
    @Synchronized
    fun attachScrollSource(root: View, list: View?) {
        val state = stateFor(root)
        ModernHookLog.info("[BIL] chrome-auto-hide: scroll source=${list?.javaClass?.name ?: "none"} size=${list?.width ?: 0}x${list?.height ?: 0}")
        val recycler = list as? RecyclerView
        val previous = state.scrollSource?.get()
        if (previous === list) {
            if (recycler != null && state.scrollListener != null) return
            if (list is AbsListView && state.absListPreDrawListener != null &&
                state.absListPreDrawObserver?.get()?.isAlive == true) return
            if (recycler == null && list !is AbsListView && state.scrollChangedListener != null &&
                state.scrollObserver?.get()?.isAlive == true) return
        }

        // A page switch starts a fresh hysteresis session. Do not carry a hidden state into
        // a newly selected tab, especially when that tab has no supported vertical feed.
        state.policy.reset()
        state.composeScrollRemainder = 0f
        listOfNotNull(state.topBar, state.searchRow, state.bottomBar).forEach(::show)

        // Only the currently visible page may drive chrome visibility. Remove the old
        // page listener before binding a newly selected tab, and clear it for unsupported lists.
        state.scrollListener?.let { listener -> (previous as? RecyclerView)?.removeOnScrollListener(listener) }
        state.absListPreDrawObserver?.get()?.takeIf { it.isAlive }?.let { observer ->
            state.absListPreDrawListener?.let(observer::removeOnPreDrawListener)
        }
        state.scrollObserver?.get()?.takeIf { it.isAlive }?.let { observer ->
            state.scrollChangedListener?.let(observer::removeOnScrollChangedListener)
        }
        state.scrollSource = null
        state.scrollListener = null
        state.absListPreDrawObserver = null
        state.absListPreDrawListener = null
        state.lastAbsFirstVisibleItem = null
        state.lastAbsFirstChildTop = 0
        state.lastAbsFirstChildHeight = 0
        state.scrollObserver = null
        state.scrollChangedListener = null

        if (recycler != null) {
            val listener = object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    onScroll(recyclerView, dy)
                }
            }
            state.scrollSource = WeakReference(recycler)
            state.scrollListener = listener
            recycler.addOnScrollListener(listener)
            return
        }

        // AbsListView has a single OnScrollListener slot, which belongs to the host app.
        // Observe pre-draw instead so the hook never replaces the host's listener.
        val absList = list as? AbsListView
        if (absList != null) {
            val observer = root.rootView.viewTreeObserver
            if (!observer.isAlive) return
            state.lastAbsFirstVisibleItem = absList.firstVisiblePosition
            state.lastAbsFirstChildTop = absList.getChildAt(0)?.top ?: 0
            state.lastAbsFirstChildHeight = absList.getChildAt(0)?.height ?: 0
            val sourceRef = WeakReference(absList)
            val rootRef = WeakReference(root.rootView)
            val listener = ViewTreeObserver.OnPreDrawListener {
                val source = sourceRef.get() ?: return@OnPreDrawListener true
                val currentRoot = rootRef.get() ?: return@OnPreDrawListener true
                val currentState = synchronized(this) {
                    states[currentRoot]?.takeIf { it.scrollSource?.get() === source }
                } ?: return@OnPreDrawListener true
                val firstChild = source.getChildAt(0) ?: return@OnPreDrawListener true
                val firstItem = source.firstVisiblePosition
                val previousItem = currentState.lastAbsFirstVisibleItem
                val previousTop = currentState.lastAbsFirstChildTop
                val previousHeight = currentState.lastAbsFirstChildHeight
                currentState.lastAbsFirstVisibleItem = firstItem
                currentState.lastAbsFirstChildTop = firstChild.top
                currentState.lastAbsFirstChildHeight = firstChild.height
                if (previousItem != null) {
                    val dy = estimateAbsListScrollDelta(
                        previousItem = previousItem,
                        previousTop = previousTop,
                        previousHeight = previousHeight,
                        currentItem = firstItem,
                        currentTop = firstChild.top,
                        currentHeight = firstChild.height
                    )
                    if (dy != 0) onScroll(source, dy)
                }
                true
            }
            // Keep the same active-source identity contract used by RecyclerView and ScrollView.
            // onScroll() rejects callbacks from stale pages, so this must be set before registration.
            state.scrollSource = WeakReference(absList)
            state.absListPreDrawObserver = WeakReference(observer)
            state.absListPreDrawListener = listener
            observer.addOnPreDrawListener(listener)
            return
        }

        // ScrollView and AndroidX NestedScrollView expose scrollY without replacing
        // the host's own OnScrollChangeListener. Observe the root VTO instead.
        if (list != null && isSupportedVerticalScrollView(list)) {
            val observer = root.rootView.viewTreeObserver
            if (!observer.isAlive) return
            val sourceRef = WeakReference(list)
            val rootRef = WeakReference(root.rootView)
            state.lastScrollY = list.scrollY
            val listener = ViewTreeObserver.OnScrollChangedListener {
                val source = sourceRef.get() ?: return@OnScrollChangedListener
                val currentRoot = rootRef.get() ?: return@OnScrollChangedListener
                val currentState = synchronized(this) {
                    states[currentRoot]?.takeIf { it.scrollSource?.get() === source }
                } ?: return@OnScrollChangedListener
                val currentY = source.scrollY
                val dy = currentY - currentState.lastScrollY
                currentState.lastScrollY = currentY
                if (dy != 0) onScroll(source, dy)
            }
            state.scrollSource = WeakReference(list)
            state.scrollObserver = WeakReference(observer)
            state.scrollChangedListener = listener
            observer.addOnScrollChangedListener(listener)
        }
    }

    private fun isSupportedVerticalScrollView(view: View): Boolean {
        return view is ScrollView || HostRecyclerAccess.isNestedScrollView(view)
    }

    @Synchronized
    fun attachBottom(bottomBar: View) {
        val state = stateFor(bottomBar.rootView)
        state.bottomBar?.takeIf { it.view.get() !== bottomBar }?.let(::show)
        state.bottomBar = target(bottomBar, direction = 1f)
        ModernHookLog.info("[BIL] chrome-auto-hide: bottom attached=${bottomBar.javaClass.name} size=${bottomBar.width}x${bottomBar.height}")
    }

    @Synchronized
    fun clearBottom(root: View) {
        val state = states[root.rootView] ?: return
        state.bottomBar?.let(::show)
        state.bottomBar = null
    }

    fun onScroll(list: View, dy: Int) {
        if (Looper.myLooper() != Looper.getMainLooper()) return
        val root = list.rootView
        val transition = synchronized(this) {
            states[root]
                ?.takeIf { it.scrollSource?.get() === list }
                ?.let { state ->
                    state.policy.onScroll(dy, atTop = !list.canScrollVertically(-1))?.let { state to it }
                }
        } ?: return
        ModernHookLog.info("[BIL] chrome-auto-hide: transition=${transition.second} dy=$dy source=${list.javaClass.name}")
        applyVisibility(transition.first, transition.second)
    }

    /** Compose LazyListState bridge. Called only for the active khome root. */
    fun onComposeScroll(root: View, delta: Float, atTop: Boolean) {
        if (Looper.myLooper() != Looper.getMainLooper() || !delta.isFinite() || delta == 0f) return
        val transition = synchronized(this) {
            val state = states[root.rootView]?.takeIf { it.composeScrollEnabled } ?: return@synchronized null
            val accumulated = state.composeScrollRemainder + delta
            val wholeDelta = accumulated.toInt()
            state.composeScrollRemainder = accumulated - wholeDelta
            if (wholeDelta == 0) return@synchronized null
            state.policy.onScroll(wholeDelta, atTop)?.let { state to (it to wholeDelta) }
        } ?: return
        ModernHookLog.info("[BIL] chrome-auto-hide: compose transition=${transition.second.first} dy=${transition.second.second} atTop=$atTop")
        applyVisibility(transition.first, transition.second.first)
    }

    @Synchronized
    fun reset(root: View) {
        val state = states[root.rootView] ?: return
        state.composeScrollEnabled = false
        state.composeScrollRemainder = 0f
        state.policy.reset()
        state.scrollListener?.let { listener ->
            (state.scrollSource?.get() as? RecyclerView)?.removeOnScrollListener(listener)
        }
        state.absListPreDrawObserver?.get()?.takeIf { it.isAlive }?.let { observer ->
            state.absListPreDrawListener?.let(observer::removeOnPreDrawListener)
        }
        state.scrollObserver?.get()?.takeIf { it.isAlive }?.let { observer ->
            state.scrollChangedListener?.let(observer::removeOnScrollChangedListener)
        }
        state.scrollSource = null
        state.scrollListener = null
        state.absListPreDrawObserver = null
        state.absListPreDrawListener = null
        state.lastAbsFirstVisibleItem = null
        state.lastAbsFirstChildTop = 0
        state.lastAbsFirstChildHeight = 0
        state.scrollObserver = null
        state.scrollChangedListener = null
        listOfNotNull(state.topBar, state.searchRow, state.bottomBar).forEach {
            show(it)
        }
    }

    private fun stateFor(root: View): State =
        states.getOrPut(root.rootView) { State() }

    private fun target(view: View, direction: Float) = Target(
        view = WeakReference(view),
        direction = direction,
        baseTranslationY = view.translationY,
        baseAlpha = view.alpha
    )

    private fun applyVisibility(state: State, visibility: HostChromeAutoHidePolicy.Visibility) {
        listOfNotNull(state.topBar, state.searchRow, state.bottomBar).forEach { target ->
            when (visibility) {
                HostChromeAutoHidePolicy.Visibility.HIDDEN -> hide(target)
                HostChromeAutoHidePolicy.Visibility.SHOWN -> show(target)
            }
        }
    }

    private fun hide(target: Target) {
        val view = target.view.get() ?: return
        val destination = target.baseTranslationY + target.direction * target.distance()
        view.animate().cancel()
        view.animate()
            .translationY(destination)
            .alpha(0f)
            .setDuration(ANIMATION_DURATION_MS)
            .withEndAction {
                val root = view.rootView
                val stillHidden = synchronized(this) {
                    states[root]?.policy?.visibility == HostChromeAutoHidePolicy.Visibility.HIDDEN
                }
                if (stillHidden) view.visibility = View.INVISIBLE
            }
    }

    private fun show(target: Target) {
        val view = target.view.get() ?: return
        val wasHidden = view.visibility != View.VISIBLE
        view.animate().cancel()
        if (wasHidden) {
            view.visibility = View.VISIBLE
            view.translationY = target.baseTranslationY + target.direction * target.distance()
            view.alpha = 0f
        }
        view.animate()
            .translationY(target.baseTranslationY)
            .alpha(target.baseAlpha)
            .setDuration(ANIMATION_DURATION_MS)
    }

    private fun isDescendantOf(candidate: View, ancestor: View): Boolean {
        var current = candidate.parent
        while (current is View) {
            if (current === ancestor) return true
            current = current.parent
        }
        return false
    }
}
