package com.beenm.bnm.ui.components

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.isSpecified
import com.beenm.bnm.core.BnmTextStyles

/**
 * 共享 UI kit 的文字出口：跟 `Text` 用法一样，但会先查一遍**文字样式覆盖**
 * （插件贡献的 `贡献.文字样式` 或 `BNM/资源/文字样式.json`）。
 *
 * 于是"把某几个字改成红色/加粗"这件事，可以完全由一个插件热更新完成，
 * 不用改 APK、不用重装。没有命中任何规则时行为和 `Text` 完全一致。
 */
@Composable
fun BnmText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = LocalTextStyle.current,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE
) {
    val context = LocalContext.current
    // 订阅版本号：插件装上/卸载、样式文件重读后正在显示的界面会自动重绘
    val revision = BnmTextStyles.revision
    val rule = remember(text, revision) { BnmTextStyles.styleFor(context, text) }
    val resolvedColor = rule?.color?.toBnmColorOr(color) ?: color
    val resolvedWeight = if (rule?.bold == true) FontWeight.Bold else fontWeight
    val resolvedStyle = rule?.fontScale?.let { scale ->
        if (style.fontSize.isSpecified) style.copy(fontSize = style.fontSize * scale) else style
    } ?: style
    Text(
        text = text,
        modifier = modifier,
        color = resolvedColor,
        style = resolvedStyle,
        fontWeight = resolvedWeight,
        textAlign = textAlign,
        overflow = overflow,
        softWrap = softWrap,
        maxLines = maxLines
    )
}
