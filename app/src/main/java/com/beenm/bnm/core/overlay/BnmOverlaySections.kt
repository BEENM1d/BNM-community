package com.beenm.bnm.core.overlay

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/**
 * BlockCmdStudio 风格的悬浮窗页面骨架。
 *
 * 页面 = 页底 + 可选分组标题 + 白色圆角卡；同一分组的多行放进同一张卡，
 * 行之间只加细分隔线。插件页面直接复用这些原语，避免逐页复制尺寸和颜色。
 */
fun BnmOverlayHost.overlayPageColumn(
    horizontalPaddingDp: Int = 12,
    topPaddingDp: Int = 4,
    bottomPaddingDp: Int = 12
): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(dp(horizontalPaddingDp), dp(topPaddingDp), dp(horizontalPaddingDp), dp(bottomPaddingDp))
    layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )
}

fun BnmOverlayHost.overlaySection(parent: LinearLayout, title: CharSequence): LinearLayout {
    val colors = palette()
    val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    row.addView(
        View(context).apply { setBackgroundColor(colors.accentFill) },
        LinearLayout.LayoutParams(dp(3), dp(11))
    )
    row.addView(
        TextView(context).apply {
            text = title
            textSize = sp(11.5f)
            setTextColor(colors.accentFill)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.06f
            includeFontPadding = false
        },
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(7) }
    )
    parent.addView(
        row,
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(13)
            bottomMargin = dp(2)
        }
    )
    return row
}

fun BnmOverlayHost.overlayCard(): LinearLayout {
    val colors = palette()
    return LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = cardBackground(colors.surface, colors.borderMuted)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) }
    }
}

/** 分组 = 左侧主题色竖条标题 + 一张卡，卡内行距由 [overlayAddCardRow] 统一补分隔线。 */
fun BnmOverlayHost.overlayGroupCard(parent: LinearLayout, title: CharSequence): LinearLayout {
    overlaySection(parent, title)
    val card = overlayCard().apply {
        setPadding(dp(12), dp(2), dp(12), dp(2))
    }
    parent.addView(card)
    return card
}

fun BnmOverlayHost.overlayCardRow(): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    setPadding(0, dp(11), 0, dp(11))
    background = ColorDrawable(Color.TRANSPARENT)
}

fun BnmOverlayHost.overlayAddCardRow(card: LinearLayout, row: View) {
    if (card.childCount > 0) {
        card.addView(
            View(context).apply { setBackgroundColor(palette().borderMuted) },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                maxOf(1, dp(1))
            )
        )
    }
    card.addView(
        row,
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    )
}

fun BnmOverlayHost.overlayLabel(
    text: CharSequence,
    sizeSp: Float = 14f,
    color: Int = palette().textPrimary,
    bold: Boolean = false,
    monospace: Boolean = false
): TextView = TextView(context).apply {
    this.text = text
    textSize = sp(sizeSp)
    setTextColor(color)
    includeFontPadding = false
    typeface = if (monospace) {
        Typeface.create(Typeface.MONOSPACE, if (bold) Typeface.BOLD else Typeface.NORMAL)
    } else if (bold) {
        Typeface.DEFAULT_BOLD
    } else {
        Typeface.DEFAULT
    }
}

fun BnmOverlayHost.overlayHint(text: CharSequence): TextView = overlayLabel(
    text = text,
    sizeSp = 11.5f,
    color = palette().textSecondary
)

fun BnmOverlayHost.overlayGroupedTextRow(
    card: LinearLayout,
    title: CharSequence,
    subtitle: CharSequence? = null,
    onClick: (() -> Unit)? = null
): LinearLayout {
    val colors = palette()
    val row = overlayCardRow()
    val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    texts.addView(overlayLabel(title, 14f, colors.textPrimary))
    if (!subtitle.isNullOrBlank()) {
        texts.addView(
            overlayLabel(subtitle, 11.5f, colors.textSecondary).apply {
                setPadding(0, dp(3), 0, 0)
            }
        )
    }
    row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    if (onClick != null) {
        row.isClickable = true
        row.setOnClickListener { onClick() }
    }
    overlayAddCardRow(card, row)
    return row
}
