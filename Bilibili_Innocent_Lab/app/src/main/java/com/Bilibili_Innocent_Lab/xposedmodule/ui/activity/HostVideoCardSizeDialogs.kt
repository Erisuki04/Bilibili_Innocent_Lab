// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: AGPL-3.0-or-later

@file:Suppress("SetTextI18n")

package com.Bilibili_Innocent_Lab.xposedmodule.ui.activity

import android.app.Dialog
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit
import com.Bilibili_Innocent_Lab.xposedmodule.R
import com.Bilibili_Innocent_Lab.xposedmodule.hook.feature.FeaturePreferences
import com.Bilibili_Innocent_Lab.xposedmodule.hook.hostui.cards.HostVideoCardStyleSpec
import com.Bilibili_Innocent_Lab.xposedmodule.settings.prefs
import com.lumen.coacervation.engine.widget.LumenSlider
import com.lumen.coacervation.engine.widget.LumenSliderOptions
import com.lumen.coacervation.engine.widget.LumenSliderRange
import com.lumen.coacervation.engine.widget.LumenSliderShape
import com.lumen.coacervation.engine.widget.LumenSliderValueFormatter
import io.github.jichuo1.meguviz.android.extensions.textColor
import kotlin.math.roundToInt

internal fun MainActivity.showHostVideoCardSizeDialog(anchor: View, onSaved: () -> Unit) {
    val density = resources.displayMetrics.density
    val dialog = Dialog(this).also { installDialogElasticInteraction(it) }
    val container = createModalContainer()
    container.addView(TextView(this).apply {
        text = getString(R.string.host_video_card_size)
        textSize = 17f
        textColor = getColor(R.color.colorTextDark)
    })
    container.addView(TextView(this).apply {
        text = getString(R.string.host_video_card_size_tip)
        textSize = 12f
        textColor = getColor(R.color.colorTextGray)
    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * density).toInt() })
    val value = TextView(this).apply {
        textSize = 16f
        textColor = getColor(R.color.colorTextDark)
        gravity = Gravity.CENTER
    }
    var selectedPercent = HostVideoCardStyleSpec.normalizeSizePercent(
        prefs().getInt(FeaturePreferences.HOST_VIDEO_CARD_SIZE_PERCENT, HostVideoCardStyleSpec.DEFAULT_SIZE_PERCENT)
    )
    value.text = "$selectedPercent%"
    val slider = LumenSlider(this).apply {
        contentDescription = getString(R.string.host_video_card_size)
        valueFormatter = LumenSliderValueFormatter { "${HostVideoCardStyleSpec.normalizeSizePercent(it.roundToInt())}%" }
        configurePreparedSkinSlider(
            slider = this,
            range = LumenSliderRange(from = 80f, to = 100f, step = 1f),
            value = selectedPercent.toFloat(),
            options = LumenSliderOptions(shape = LumenSliderShape.CAPSULE, showTicks = false)
        )
        setOnValueChangeListener { _, rawValue, fromUser ->
            if (!fromUser) return@setOnValueChangeListener
            selectedPercent = HostVideoCardStyleSpec.normalizeSizePercent(rawValue.roundToInt())
            value.text = "$selectedPercent%"
        }
    }
    container.addView(value, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (16 * density).toInt() })
    container.addView(slider, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (8 * density).toInt() })
    fun save(percent: Int) {
        val normalized = HostVideoCardStyleSpec.normalizeSizePercent(percent)
        runCatching { prefs().edit { putInt(FeaturePreferences.HOST_VIDEO_CARD_SIZE_PERCENT, normalized) } }
            .onSuccess {
                onSaved()
                dismissWithAnimation(dialog, container) {}
            }.onFailure {
                Log.e("BilibiliInnocentLab", "write host video card size failed", it)
            }
    }
    container.addView(createGitHubMenuRow(
        title = getString(R.string.host_video_card_size_default),
        subtitle = "",
        highlight = selectedPercent == 100
    ) { save(100) },
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * density).toInt() })
    val buttons = LinearLayout(this).apply { gravity = Gravity.END }
    listOf(R.string.dialog_cancel, R.string.dialog_confirm).forEach { label ->
        buttons.addView(TextView(this).apply {
            text = getString(label)
            textSize = 15f
            textColor = if (label == R.string.dialog_confirm) monetColors.primary else getColor(R.color.colorTextGray)
            setPadding((20 * density).toInt(), (14 * density).toInt(), (20 * density).toInt(), (14 * density).toInt())
            background = selfRippleBackground(14f)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (label == R.string.dialog_confirm) save(selectedPercent)
                else dismissWithAnimation(dialog, container) {}
            }
        })
    }
    container.addView(buttons, LinearLayout.LayoutParams(-1, -2))
    presentModalDialog(dialog, container, anchor, onDismissed = { slider.dispose() })
}
