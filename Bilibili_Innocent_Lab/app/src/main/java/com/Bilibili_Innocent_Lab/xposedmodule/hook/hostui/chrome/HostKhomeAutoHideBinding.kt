// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: AGPL-3.0-or-later

package com.Bilibili_Innocent_Lab.xposedmodule.hook.hostui.chrome

import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import com.Bilibili_Innocent_Lab.xposedmodule.hook.hostui.common.HostChromeAutoHideBinding
import com.Bilibili_Innocent_Lab.xposedmodule.hook.modern.ModernHookLog
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Bridges the khome Compose lifecycle to the existing View-based auto-hide policy.
 *
 * The feed itself is still a native vertical RecyclerView inside the active ViewPager2 page.
 * We resolve that page on pre-draw, so a stale/off-screen page can never keep driving the bars.
 */
internal object HostKhomeAutoHideBinding {
    // activeList is a pure view-tree query on the existing khome top-float helper.
    private val topFloat = HostKhomeTopFloat()
    private class Lease(owner: View) : View.OnAttachStateChangeListener {
        private val owner = WeakReference(owner)
        private var root = WeakReference(owner.rootView as? ViewGroup)
        private var observer: WeakReference<ViewTreeObserver>? = null
        private var active = true
        private var topBar: WeakReference<View>? = null
        private var searchRow: WeakReference<View>? = null
        private var bottomBar: WeakReference<View>? = null
        private var hasScrollSourceSnapshot = false
        private var scrollSourceSnapshot: WeakReference<View>? = null

        val isActive: Boolean get() = active

        private val preDraw = ViewTreeObserver.OnPreDrawListener {
            sync()
            true
        }

        fun start() {
            owner.get()?.addOnAttachStateChangeListener(this)
            observe()
            sync()
        }

        private fun observe() {
            val view = owner.get() ?: return
            val decor = view.rootView as? ViewGroup ?: return
            if (!view.isAttachedToWindow || !decor.isAttachedToWindow) return
            val current = decor.viewTreeObserver
            if (!current.isAlive || observer?.get() === current) return
            stopObserving()
            current.addOnPreDrawListener(preDraw)
            observer = WeakReference(current)
        }

        private fun sync() {
            val view = owner.get() ?: return
            val decor = view.rootView as? ViewGroup ?: return
            if (!view.isAttachedToWindow || !decor.isAttachedToWindow) return
            val previousRoot = root.get()
            if (previousRoot !== decor) previousRoot?.let {
                HostChromeAutoHideBinding.reset(it)
                HostChromeAutoHideBinding.clearBottom(it)
                hasScrollSourceSnapshot = false
                scrollSourceSnapshot = null
            }
            root = WeakReference(decor)
            activeRoot = WeakReference(decor)
            observe()

            val headerId = view.resources.getIdentifier("main_top_layout", "id", view.context.packageName)
            val frame = HostKhomeTopFloat.locate(view, headerId)
            if (frame == null) {
                if (activeRoot.get() === decor) activeRoot.clear()
                HostChromeAutoHideBinding.reset(decor)
                HostChromeAutoHideBinding.clearBottom(decor)
                topBar = null
                searchRow = null
                bottomBar = null
                hasScrollSourceSnapshot = false
                scrollSourceSnapshot = null
                return
            }

            if (topBar?.get() !== frame.appBar || searchRow?.get() !== frame.header) {
                HostChromeAutoHideBinding.attachTop(decor, frame.appBar, frame.header)
                topBar = WeakReference(frame.appBar)
                searchRow = frame.header?.let { WeakReference(it) }
            }
            val activeList = topFloat.activeList(frame)
            if (!hasScrollSourceSnapshot || scrollSourceSnapshot?.get() !== activeList) {
                HostChromeAutoHideBinding.attachScrollSource(decor, activeList)
                ModernHookLog.info("[BIL] chrome-auto-hide: khome frame=${frame.appBar.javaClass.name} content=${frame.content?.javaClass?.name ?: "none"} feed=${activeList?.javaClass?.name ?: "none"}")
                scrollSourceSnapshot = activeList?.let(::WeakReference)
                hasScrollSourceSnapshot = true
            }

            val tabHostId = view.resources.getIdentifier("tab_host", "id", view.context.packageName)
            val tabHost = if (tabHostId != 0) decor.findViewById<View>(tabHostId) else null
            val composeOwner = tabHost?.let(::findAndroidComposeView)
            val bottom = composeOwner?.let { HostKhomeBottomFloat.locate(it)?.host }
            if (bottom != null) {
                if (bottomBar?.get() !== bottom) {
                    HostChromeAutoHideBinding.attachBottom(bottom)
                    ModernHookLog.info("[BIL] chrome-auto-hide: khome bottom target found")
                    bottomBar = WeakReference(bottom)
                }
            } else if (bottomBar?.get() != null) {
                HostChromeAutoHideBinding.clearBottom(decor)
                bottomBar = null
            }
        }

        private fun findAndroidComposeView(root: View): View? {
            if (root.javaClass.name == "androidx.compose.ui.platform.AndroidComposeView") return root
            if (root !is ViewGroup) return null
            for (index in 0 until root.childCount) {
                findAndroidComposeView(root.getChildAt(index))?.let { return it }
            }
            return null
        }

        private fun stopObserving() {
            observer?.get()?.takeIf { it.isAlive }?.removeOnPreDrawListener(preDraw)
            observer = null
        }

        fun close() {
            val key = owner.get()
            synchronized(this@HostKhomeAutoHideBinding) {
                if (!active) return
                active = false
                if (key != null && leases[key] === this) leases.remove(key)
            }
            stopObserving()
            key?.removeOnAttachStateChangeListener(this)
            root.get()?.let {
                HostChromeAutoHideBinding.reset(it)
                HostChromeAutoHideBinding.clearBottom(it)
            }
        }

        override fun onViewAttachedToWindow(v: View) {
            observe()
            sync()
        }

        override fun onViewDetachedFromWindow(v: View) {
            // Compose owners can be temporarily detached during host page/window changes.
            // Keep the lease so the same owner can rebind when it is attached again.
            stopObserving()
            if (activeRoot.get() === root.get()) activeRoot.clear()
            root.get()?.let {
                HostChromeAutoHideBinding.reset(it)
                HostChromeAutoHideBinding.clearBottom(it)
            }
            topBar = null
            searchRow = null
            bottomBar = null
            hasScrollSourceSnapshot = false
            scrollSourceSnapshot = null
        }
    }

    private val leases = WeakHashMap<View, Lease>()
    private var activeRoot = WeakReference<ViewGroup>(null)

    /** Forward Compose LazyListState deltas to the currently attached khome chrome root. */
    @Synchronized
    fun onComposeScroll(delta: Float, atTop: Boolean) {
        activeRoot.get()?.let { HostChromeAutoHideBinding.onComposeScroll(it, delta, atTop) }
    }

    @Synchronized
    fun attach(owner: View) {
        val existing = leases[owner]
        if (existing?.isActive == true) return
        leases.remove(owner)
        val lease = Lease(owner)
        leases[owner] = lease
        lease.start()
    }
}
