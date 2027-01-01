package com.beenm.bnm.core.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

/** 宿主统一剪贴板写入：插件/内核共用，避免各自复制一份实现。 */
fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}
