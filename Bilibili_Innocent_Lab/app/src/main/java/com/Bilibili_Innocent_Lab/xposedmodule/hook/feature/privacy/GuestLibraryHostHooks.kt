// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: AGPL-3.0-or-later

package com.Bilibili_Innocent_Lab.xposedmodule.hook.feature.privacy

import com.Bilibili_Innocent_Lab.xposedmodule.runtime.ref.isSubclassOf
import android.app.Activity
import com.Bilibili_Innocent_Lab.xposedmodule.hook.feature.HookEnvironment
import com.Bilibili_Innocent_Lab.xposedmodule.runtime.KavaMemberLookup as Lookup
import androidx.core.net.toUri
import com.Bilibili_Innocent_Lab.xposedmodule.runtime.ref.classOf
import com.Bilibili_Innocent_Lab.xposedmodule.runtime.ref.isStatic

internal class GuestLibraryHostHooks(
    private val library: GuestLibraryRuntime,
    private val isGuest: () -> Boolean,
    private val history: GuestNativeHistoryHooks
) {
    private val followPage = GuestFollowListPage(library, isGuest)
    private val followGroupBindings = GuestFollowGroupBindings<GuestLibraryRuntime.Token>()

    var localListsInstalled: Boolean = false
        private set

    fun install(env: HookEnvironment): Int {
        val loader = env.classLoader ?: return 0
        library.nativePage = { activity, section ->
            if (section in setOf("history", "favorites", "follows", "watchLater")) { openNative(activity, section); true } else false
        }
        var installed = 0
        // Each entry reports its own outcome: the log channel keeps only the first line per key, so one shared key
        // hid which of these host-version-bound entries were actually missing. Status carries the failure kind only.
        fun attempt(name: String, action: () -> Unit): Boolean =
            runCatching(action).onSuccess {
                installed++
                env.reportStatus("guest_library_$name", "installed")
            }.onFailure {
                env.logError("guest_library_entry_$name", "[BIL] Local library entry unavailable: $name")
                env.reportStatus("guest_library_$name", "missing:${it.javaClass.simpleName}")
            }.isSuccess
        attempt("native_favorite") { GuestNativeFavoriteHooks(library, isGuest).install(env) }
        // Keep the standalone follows page support; only its Mine-page entry/count interception is retired.
        if (attempt("follow_page") { followPage.install(env) }) {
            env.reportStatus("guest_library_native_follow_list", "skipped-follow-page")
        } else {
            env.reportStatus("guest_library_mine_follow_entry", "skipped-no-follow-page")
            attempt("native_follow_list") { GuestNativeFollowListHooks(library, isGuest).install(env) }
        }
        attempt("native_history") { history.install(env) }
        attempt("native_watch_later") { GuestNativeWatchLaterHooks(library, isGuest).install(env) }
        attempt("native_watch_later_add") { GuestNativeWatchLaterAddHooks(library, isGuest).install(env) }
        val nativeLists = GuestNativeListHttpHooks(library, isGuest, followGroupBindings)
        val localLists = attempt("native_list_http") { nativeLists.install(env) }
        localListsInstalled = localLists
        val groupPages = if (localLists && nativeLists.followGroupClonesInstalled) {
            attempt("native_follow_group_pages") { GuestNativeFollowGroupPages(library, isGuest, followGroupBindings).install(env) }
        } else {
            env.reportStatus("guest_library_native_follow_group_pages", "skipped-no-local-boundary")
            false
        }
        // The 8.97+ add flow posts a real request once the login gate is passed; only the short circuit keeps it local.
        if (localLists) attempt("watch_later_login_scope") { GuestWatchLaterLoginScope(isGuest).install(env) }
        else env.reportStatus("guest_library_watch_later_login_scope", "skipped-no-local-lists")

        // The host's follow broadcast: mirrors H5 and other host follow buttons into the library, and the space page back.
        attempt("space_follow") { GuestSpaceFollowSync(library, isGuest).install(env) }
        attempt("video_follow_initial") { GuestVideoFollowInitialState(library, isGuest).install(env) }
        attempt("lottie_follow") { GuestLottieFollowButton(library, isGuest).install(env) }
        var videoFollowConfirmation: GuestHostFollowConfirmation? = null
        attempt("video_follow_confirmation") {
            videoFollowConfirmation = GuestHostFollowConfirmation(library, isGuest).also { it.install(env) }
        }
        val confirmation = videoFollowConfirmation
        if (groupPages && confirmation != null) attempt("native_follow_group_menu") {
            confirmation.followedMenu = GuestNativeFollowGroupMenu(library, followGroupBindings, confirmation).also { it.install(env) }
        } else env.reportStatus("guest_library_native_follow_group_menu", "skipped-no-safe-pages")
        attempt("follow_button") {
            val access = PrivacyHostAccess(loader)
            val helper = access.type("com.bilibili.relation.utils.FollowFlowHelper")
            val mid = requireNotNull(
                Lookup.fieldOrNull(helper, "c")?.takeIf { !it.isStatic && it.type == classOf<Long>() }
                    ?: PrivacyStructuralResolver.uniqueField(helper) { !it.isStatic && it.type == classOf<Long>() }
            )
            val callback = requireNotNull(
                Lookup.fieldOrNull(helper, "i")?.takeIf { !it.isStatic }
                    ?: PrivacyStructuralResolver.uniqueField(helper) {
                        !it.isStatic && !it.type.isPrimitive &&
                            Lookup.methodOrNull(it.type, "onFollowSuccess") != null &&
                            Lookup.methodOrNull(it.type, "onUnFollowSuccess") != null
                    }
            )
            // The host's success path: the callback may show its own feedback, otherwise the host toasts, and then it
            // broadcasts the change to every page following this person. Without these pieces the module toasts instead.
            val listener = access.type("com.bilibili.relation.FollowStateManager\$FollowChangeListener")
            // Declared as the lambda class that implements the listener, not as the interface.
            val changed = Lookup.declaredFields(helper, makeAccessible = true) { !it.isStatic && it.type isSubclassOf listener }.singleOrNull()
            val manager = access.type("com.bilibili.relation.FollowStateManager")
            val broadcast = Lookup.methodOrNull(manager, "notify", classOf<Long>(), classOf<Boolean>(), listener)
                ?.takeIf { !it.isStatic }
            val getInstance = Lookup.methodOrNull(manager, "getInstance")?.takeIf { it.isStatic }
            val toast = Lookup.methodOrNull(access.type("com.bilibili.droid.ToastHelper"), "showToastShort",
                classOf<android.content.Context>(), classOf<String>())?.takeIf { it.isStatic }
            val native = changed != null && broadcast != null && getInstance != null && toast != null
            env.reportStatus("guest_library_follow_button_feedback", if (native) "host" else
                "module:" + listOfNotNull("listener".takeIf { changed == null }, "notify".takeIf { broadcast == null },
                    "instance".takeIf { getInstance == null }, "toast".takeIf { toast == null }).joinToString(","))
            // 8.84 declares only (Context, String); later builds add the (Context, String, Rect) overload.
            // Hook every overload this build declares (both are real click entries); none means skip.
            val overloads = listOf(arrayOf(classOf<android.content.Context>(), classOf<String>()),
                arrayOf(classOf<android.content.Context>(), classOf<String>(), classOf<android.graphics.Rect>()))
                .filter { PrivacyStructuralResolver.method(helper, "onButtonClick", *it) != null }
            require(overloads.isNotEmpty()) { "FollowFlowHelper.onButtonClick missing" }
            for (types in overloads) {
                env.registrar.exact("guest.library.follow.${types.size}", helper, "onButtonClick", *types) {
                    before {
                        if (!isGuest()) return@before
                        result = null
                        val current = instance ?: return@before
                        val uid = mid.getLong(current)
                        if (uid <= 0) return@before
                        val weak = java.lang.ref.WeakReference(current)
                        val context = argOrNull(0) as? android.content.Context
                        val weakContext = context?.let { java.lang.ref.WeakReference(it) }
                        val finish: (Boolean) -> Unit = { following ->
                            weak.get()?.let { target ->
                                if (mid.getLong(target) == uid) {
                                    access.call(target, "setIsAttention", following)
                                    val handled = callback.get(target)?.let { cb ->
                                        access.call(cb, if (following) "onFollowSuccess" else "onUnFollowSuccess")
                                    } == true
                                    if (changed != null && broadcast != null && getInstance != null && toast != null) {
                                        val hostContext = weakContext?.get()
                                        val strings = hostContext?.let(GuestLibraryStrings::resolve)
                                        if (!handled && strings != null) toast.invoke(null, hostContext, if (following) strings.followed else strings.unfollowed)
                                        val instanceObj = getInstance.invoke(null)
                                        val listenerObj = changed.get(target)
                                        if (instanceObj != null && listenerObj != null) {
                                            broadcast.invoke(instanceObj, uid, following, listenerObj)
                                        }
                                    }
                                }
                            }
                        }
                        val confirmation = videoFollowConfirmation
                        if (context != null && confirmation?.canHandle(current) == true) {
                            confirmation.click(current, context, uid, announce = !native, done = finish)
                        } else {
                            library.toggleFollow(uid, announce = !native, done = finish)
                        }
                    }
                }
            }
        }
        attempt("video_menu_watch_later") {
            val access = PrivacyHostAccess(loader)
            val menu = access.type("com.bilibili.ship.theseus.united.page.toolbar.MenuService")
            val activity = requireNotNull(
                Lookup.fieldOrNull(menu, "b")?.takeIf { !it.isStatic && it.type isSubclassOf classOf<Activity>() }
                    ?: PrivacyStructuralResolver.uniqueField(menu) { !it.isStatic && it.type isSubclassOf classOf<Activity>() }
            )
            val unit = requireNotNull(Lookup.fieldOrNull(access.type("kotlin.Unit"), "INSTANCE")).get(null)
            val manager = access.type("tv.danmaku.bili.ui.watchlater.widget.WatchLaterManagerV2")
            val singleton = requireNotNull(
                (Lookup.fieldOrNull(manager, "a")?.takeIf { it.isStatic && manager.isAssignableFrom(it.type) }
                    ?: PrivacyStructuralResolver.uniqueField(manager) { it.isStatic && manager.isAssignableFrom(it.type) })
                    ?.get(null)
            )
            val addLaterMethod = Lookup.methodOrNull(
                manager,
                "j",
                classOf<Activity>(),
                classOf<String>(),
                classOf<String>(),
                classOf<String>(),
                classOf<Int>(),
                classOf<Boolean>(),
                classOf<Int>()
            ) ?: PrivacyStructuralResolver.uniqueMethod(manager) {
                !it.isStatic && it.parameterTypes.contentEquals(
                    arrayOf(
                        classOf<Activity>(),
                        classOf<String>(),
                        classOf<String>(),
                        classOf<String>(),
                        classOf<Int>(),
                        classOf<Boolean>(),
                        classOf<Int>()
                    )
                )
            }
            env.registrar.exact("guest.library.watch_later", menu, "P1", menu) {
                before {
                    if (!isGuest()) return@before
                    result = unit
                    val target = argOrNull(0) ?: return@before
                    val host = activity.get(target) as? Activity ?: return@before
                    val repository = requireNotNull(Lookup.fieldOrNull(menu, "e")?.get(target))
                    val episode = requireNotNull(access.call(repository, "c"))
                    val aid = (access.call(episode, "a") as Number).toLong()
                    if (addLaterMethod != null) {
                        addLaterMethod.invoke(singleton, host, aid.toString(), null, "", 0, true, 0)
                    } else {
                        access.call(singleton, "j", host, aid.toString(), null, "", 0, true, 0)
                    }
                }
            }
        }
        return installed
    }

    private fun openNative(activity: Activity, section: String) {
        when (section) {
            "history" -> activity.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                "bilibili://history".toUri()).setPackage(activity.packageName))
            "favorites" -> activity.startActivity(android.content.Intent().setClassName(activity.packageName,
                "tv.danmaku.bili.ui.favorites.FavoritesActivityV2"))
            "watchLater" -> activity.startActivity(android.content.Intent().setClassName(activity.packageName,
                "tv.danmaku.bili.ui.main2.WatchLaterActivity"))
            // 8.84-8.91 have the activity page; 8.92+ the fragment page, and without either the simple list stays.
            "follows" -> if (!followPage.open(activity)) {
                if (Lookup.classOrNull(activity.classLoader, GuestNativeFollowListHooks.ACTIVITY) != null) {
                    // Both local pages read the same marker from the activity's intent.
                    activity.startActivity(android.content.Intent().setClassName(activity.packageName, GuestFollowListPage.ACTIVITY)
                        .putExtra(GuestFollowListPage.EXTRA, true))
                } else library.show(activity, section)
            }
            else -> library.show(activity, section)
        }
    }

    companion object {

        fun sectionForUri(uri: String?): String? = when (uri?.substringBefore('?')?.trimEnd('/')) {
            "bilibili://main/drawer/history" -> "history"
            "bilibili://main/drawer/favorites", "bilibili://main/favorite",
            "bilibili://user_center/favourite", "bilibili://user_center/favourite2",
            "bilibili://user_center/favorite_v2/favorite",
            "bilibili://user_center/favorite_v2/favorite/folders" -> "favorites"
            "bilibili://main/drawer/watch-later", "bilibili://user_center/watch_later_v2",
            "bilibili://compose/watch_later/kntr" -> "watchLater"
            else -> null
        }
    }
}
