// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: AGPL-3.0-or-later

package com.Bilibili_Innocent_Lab.xposedmodule.hook.adapter

import com.Bilibili_Innocent_Lab.xposedmodule.hook.StartupAdapterPlan
import com.Bilibili_Innocent_Lab.xposedmodule.hook.VersionAdapter
import com.Bilibili_Innocent_Lab.xposedmodule.hook.VersionAdapter.AdaptDecision
import com.Bilibili_Innocent_Lab.xposedmodule.hook.VersionAdapter.AdaptResult
import com.Bilibili_Innocent_Lab.xposedmodule.hook.VersionAdapter.AdaptState
import com.Bilibili_Innocent_Lab.xposedmodule.hook.VersionAdapter.CommentPurifyPoints
import com.Bilibili_Innocent_Lab.xposedmodule.hook.VersionAdapter.PausePoints
import com.Bilibili_Innocent_Lab.xposedmodule.hook.VersionAdapter.PlayerQualityPoints
import com.Bilibili_Innocent_Lab.xposedmodule.hook.adapter.locators.MediaQualityAndPlayerLocator

/**
 * 启动期适配决策、`AdaptResult` 缓存合并与启动排除裁剪器：
 * 同步 29 家族由 [SyncFamilyRegistry] 驱动，独立 DEX 字段由 [DexFeatureRegistry] 驱动。
 */
internal object AdaptResultMerger {

    /** 旧缓存仍可能含有 Mine 字段；它们不能重新进入当前运行结果。 */
    private fun withoutRetiredMine(result: AdaptResult): AdaptResult = result.copy(
        mineEntry = null,
        mineVip = null,
        mineComponents = null,
        mineAccountMine = null,
        coverage = result.coverage?.without(AdaptPlanCatalog.retiredFamilies),
        diagnostics = result.diagnostics.filterNot { it.id.startsWith("mine.") }
    )
    internal fun adaptDecision(
        usable: AdaptResult?, refreshRequested: Boolean,
        coverageMissing: Set<PointFamily>, staleDomains: Set<AdaptDomain> = emptySet()
    ): AdaptDecision = when {
        usable == null || refreshRequested -> AdaptDecision.ADAPT
        coverageMissing.isNotEmpty() || staleDomains.isNotEmpty() -> AdaptDecision.SUPPLEMENT_SILENTLY
        else -> AdaptDecision.REUSE
    }

    internal fun mergeRuntimeWithCached(runtime: AdaptResult?, rawCached: AdaptResult?): AdaptResult? {
        val live = runtime?.let(::withoutRetiredMine)
        val cached = rawCached?.let {
            val stale = AdaptDomainCatalog.staleDomains(it.domainRuleVersions)
            withoutRetiredMine(if (stale.isEmpty()) it else it.withoutDomains(stale))
        }
        if (live == null) return cached
        if (cached == null) return live
        val retainedQuickLocateIds = DexFeatureRegistry.quickLocateMissingRetainedDiagnosticIds
        val mergedDiagnostics = (live.diagnostics.asSequence().map { it.id } + cached.diagnostics.asSequence().map { it.id })
            .distinct().mapNotNull { id ->
                val liveDiagnostic = live.diagnosticsById[id]
                val stored = cached.diagnosticsById[id]
                when {
                    liveDiagnostic == null -> stored
                    stored == null -> liveDiagnostic
                    liveDiagnostic.state == AdaptState.NOT_APPLICABLE && liveDiagnostic.detail == VersionAdapter.PLAN_NOT_REQUESTED -> stored
                    liveDiagnostic.state == AdaptState.NOT_REQUESTED -> liveDiagnostic
                    stored.state == AdaptState.FOUND && liveDiagnostic.state != AdaptState.FOUND -> stored
                    id.startsWith(AdaptAssistGate.ID_PREFIX) && stored.state == AdaptState.FOUND -> stored
                    id == KotlinDefaultWordsLocator.DIAGNOSTIC && live.homeTopBar?.kotlinDefaultWords == null && stored.state == AdaptState.MISSING -> stored
                    id in retainedQuickLocateIds && stored.state == AdaptState.MISSING && liveDiagnostic.state == AdaptState.NOT_APPLICABLE && liveDiagnostic.detail == "quick-locate" -> stored
                    else -> liveDiagnostic
                }
            }.toList()
        val draft = AdaptResultDraft.from(live).apply {
            biliVersionCode = cached.biliVersionCode
            ts = cached.ts
            hostFingerprint = cached.hostFingerprint
            diagnostics = mergedDiagnostics
            dexSourceFingerprint = cached.dexSourceFingerprint
            coverage = AdaptCoverage.merge(live.coverage, cached.coverage)?.without(AdaptPlanCatalog.retiredFamilies)
            domainRuleVersions = cached.domainRuleVersions
        }
        SyncFamilyRegistry.mergeAll(live, cached, draft)
        // 显式保留 pause.apiEntry 与 commentPurify 合并契约锚点
        val mergedPauseRequests = (runtime.pause.requestMethods + cached.pause.requestMethods).distinct()
        draft.pause = PausePoints(
            requestMethods = mergedPauseRequests,
            legacyCallback = if (mergedPauseRequests.isEmpty()) runtime.pause.legacyCallback ?: cached.pause.legacyCallback else null,
            panelShow = runtime.pause.panelShow ?: cached.pause.panelShow,
            countdown = runtime.pause.countdown ?: cached.pause.countdown,
            apiEntry = runtime.pause.apiEntry ?: cached.pause.apiEntry
        )
        draft.commentPurify = mergeCommentPurify(runtime.commentPurify, cached.commentPurify)
        DexFeatureRegistry.mergeAll(live, cached, draft)
        return applyStartupExclusions(draft.build())
    }

    internal fun applyStartupExclusions(result: AdaptResult): AdaptResult {
        val clean = withoutRetiredMine(result)
        if (clean.startupExcluded.isEmpty()) return clean
        val draft = AdaptResultDraft.from(clean)
        SyncFamilyRegistry.stripStartupExcluded(clean.startupExcluded, draft)
        draft.diagnostics = clean.diagnostics.map { d ->
            if (d.id == "protocol.structure" || StartupAdapterPlan.diagnosticFamily(d.id)?.name in clean.startupExcluded) {
                d.copy(state = AdaptState.NOT_REQUESTED, detail = "startup-not-requested")
            } else d
        }
        return withoutRetiredMine(draft.build())
    }

    internal fun mergePlayerQuality(live: PlayerQualityPoints?, cached: PlayerQualityPoints?): PlayerQualityPoints? {
        live ?: return cached
        cached ?: return live
        val global = if (MediaQualityAndPlayerLocator.usesLegacyQualityHelper(live) &&
            cached.defaultQualityMethod != null && !MediaQualityAndPlayerLocator.usesLegacyQualityHelper(cached)) {
            cached.defaultQualityMethod
        } else live.defaultQualityMethod ?: cached.defaultQualityMethod
        return PlayerQualityPoints(
            global, (live.capabilitySignals + cached.capabilitySignals).distinct(),
            StoryQualityLocator.merge(live.story, cached.story), live.normalAutoSwitch ?: cached.normalAutoSwitch
        )
    }

    internal fun mergeCommentPurify(live: CommentPurifyPoints?, cached: CommentPurifyPoints?): CommentPurifyPoints? = when {
        live == null -> cached
        cached == null -> live
        else -> live.copy(quickReplyDialogMethods = live.quickReplyDialogMethods.ifEmpty { cached.quickReplyDialogMethods })
    }
}
