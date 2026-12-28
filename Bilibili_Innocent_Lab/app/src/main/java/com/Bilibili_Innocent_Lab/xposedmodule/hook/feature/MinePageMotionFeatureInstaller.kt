// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: AGPL-3.0-or-later

package com.Bilibili_Innocent_Lab.xposedmodule.hook.feature

import android.animation.ValueAnimator
import android.os.Build
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.Bilibili_Innocent_Lab.xposedmodule.runtime.KavaMemberLookup
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * “我的”页只在真正变为可见时播放轻量入场，不改 Fragment 事务、不接管宿主导航。
 * 通过官方 HomeUserCenterFragment 身份收窄范围，其他页面和底栏保持原样。
 */
internal class MinePageMotionFeatureInstaller : FeatureInstaller {
    override val id: String = ID

    override fun install(environment: HookEnvironment): FeatureInstallResult {
        if (environment.processName != TARGET_PACKAGE) {
            return FeatureInstallResult.Skipped("non-main-process")
        }
        val loader = environment.classLoader
            ?: return FeatureInstallResult.Skipped("missing-classloader")
        val fragment = KavaMemberLookup.classOrNull(loader, FRAGMENT_BASE)
            ?: return FeatureInstallResult.Skipped("missing-fragment")
        val resume = KavaMemberLookup.methodOrNull(fragment, "onResume")
            ?: return FeatureInstallResult.Skipped("missing-on-resume")
        val pause = KavaMemberLookup.methodOrNull(fragment, "onPause")
            ?: return FeatureInstallResult.Skipped("missing-on-pause")
        val hiddenChanged = KavaMemberLookup.methodOrNull(
            fragment, "onHiddenChanged", Boolean::class.javaPrimitiveType!!
        ) ?: return FeatureInstallResult.Skipped("missing-hidden-callback")
        val getView = KavaMemberLookup.methodOrNull(fragment, "getView")
            ?: return FeatureInstallResult.Skipped("missing-fragment-view")
        val isVisible = KavaMemberLookup.methodOrNull(fragment, "isVisible")
            ?: return FeatureInstallResult.Skipped("missing-visible-state")
        val motion = MinePageMotionController(getView, isVisible)

        environment.registrar.exact("mine_page_motion.resume", resume.declaringClass, resume.name, *resume.parameterTypes) {
            after {
                if (!hasThrowable) motion.onResume(instance)
            }
        }
        environment.registrar.exact("mine_page_motion.pause", pause.declaringClass, pause.name, *pause.parameterTypes) {
            after {
                if (!hasThrowable) motion.onPause(instance)
            }
        }
        environment.registrar.exact(
            "mine_page_motion.hidden",
            hiddenChanged.declaringClass,
            hiddenChanged.name,
            *hiddenChanged.parameterTypes
        ) {
            after {
                if (hasThrowable) return@after
                val hidden = argOrNull(0) as? Boolean ?: return@after
                motion.onHiddenChanged(instance, hidden)
            }
        }
        environment.reportRuntimeEvidence(ID, FeatureRuntimeStage.ADAPTED)
        environment.reportStatus(ID, "installed:hooks=3")
        return FeatureInstallResult.Installed(3)
    }

    private class MinePageMotionController(
        private val getView: java.lang.reflect.Method,
        private val isVisible: java.lang.reflect.Method
    ) {
        private data class Baseline(
            val alpha: Float,
            val translationY: Float,
            val scaleX: Float,
            val scaleY: Float
        )

        private val visibility = WeakHashMap<Any, Boolean>()
        private val baselines = WeakHashMap<View, Baseline>()

        fun onResume(fragment: Any?) = sync(fragment)
        fun onHiddenChanged(fragment: Any?, hidden: Boolean) {
            if (hidden) markHidden(fragment) else sync(fragment)
        }
        fun onPause(fragment: Any?) = markHidden(fragment)

        private fun markHidden(fragment: Any?) {
            if (isMine(fragment)) synchronized(visibility) { visibility[fragment!!] = false }
        }

        private fun sync(fragment: Any?) {
            if (!isMine(fragment)) return
            val target = fragment!!
            val root = runCatching { getView.invoke(target) as? View }.getOrNull() ?: return
            val visible = runCatching { isVisible.invoke(target) as? Boolean == true }.getOrDefault(false)
            if (!visible || !root.isAttachedToWindow || !root.isShown) {
                synchronized(visibility) { visibility[target] = false }
                return
            }
            val shouldAnimate = synchronized(visibility) {
                val wasVisible = visibility[target] == true
                visibility[target] = true
                MinePageMotionPolicy.shouldEnter(isMinePage = true, isVisible = true, wasVisible = wasVisible)
            }
            if (!shouldAnimate) return
            val fragmentRef = WeakReference(target)
            val rootRef = WeakReference(root)
            root.post {
                val currentFragment = fragmentRef.get() ?: return@post
                val currentRoot = rootRef.get() ?: return@post
                if (!currentRoot.isAttachedToWindow || !currentRoot.isShown ||
                    runCatching { isVisible.invoke(currentFragment) as? Boolean == true }.getOrDefault(false).not()
                ) return@post
                enter(currentRoot)
            }
        }

        private fun enter(root: View) {
            val baseline = synchronized(baselines) {
                baselines[root] ?: Baseline(root.alpha, root.translationY, root.scaleX, root.scaleY)
                    .also { baselines[root] = it }
            }
            root.animate().cancel()
            if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) {
                root.alpha = baseline.alpha
                root.translationY = baseline.translationY
                root.scaleX = baseline.scaleX
                root.scaleY = baseline.scaleY
                return
            }
            val density = root.resources.displayMetrics.density
            root.alpha = baseline.alpha * MinePageMotionPolicy.ENTER_ALPHA
            root.translationY = baseline.translationY + MinePageMotionPolicy.ENTER_OFFSET_DP * density
            root.scaleX = baseline.scaleX * MinePageMotionPolicy.ENTER_SCALE
            root.scaleY = baseline.scaleY * MinePageMotionPolicy.ENTER_SCALE
            root.animate()
                .alpha(baseline.alpha)
                .translationY(baseline.translationY)
                .scaleX(baseline.scaleX)
                .scaleY(baseline.scaleY)
                .setDuration(MinePageMotionPolicy.DURATION_MS)
                .setInterpolator(DecelerateInterpolator(1.5f))
                .withEndAction {
                    root.alpha = baseline.alpha
                    root.translationY = baseline.translationY
                    root.scaleX = baseline.scaleX
                    root.scaleY = baseline.scaleY
                }
                .start()
        }

        private fun isMine(fragment: Any?): Boolean =
            fragment != null && fragment.javaClass.name == MINE_FRAGMENT

        companion object {
            private const val MINE_FRAGMENT =
                "tv.danmaku.bili.ui.main2.mine.HomeUserCenterFragment"
        }
    }

    companion object {
        const val ID = "host_mine_page_motion"
        private const val TARGET_PACKAGE = "tv.danmaku.bili"
        private const val FRAGMENT_BASE = "androidx.fragment.app.Fragment"
    }
}

/** 可独立验证的入场参数，避免动画数值散落在宿主 Hook 回调中。 */
internal object MinePageMotionPolicy {
    const val DURATION_MS = 280L
    const val ENTER_OFFSET_DP = 18f
    const val ENTER_ALPHA = 0.94f
    const val ENTER_SCALE = 0.985f

    fun shouldEnter(isMinePage: Boolean, isVisible: Boolean, wasVisible: Boolean): Boolean =
        isMinePage && isVisible && !wasVisible
}
