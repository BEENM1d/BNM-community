package com.beenm.bnm.core

import android.content.Context
import android.content.Intent

/**
 * 内核契约：打开 App 主界面（组合根 MainActivity）。
 *
 * 插件一律不直接引用根包组合根，统一走这里：
 * 这样换壳 / 改入口时插件不用动，边界检查也不会因为「插件 → 宿主实现」报错。
 */
fun mainUiIntent(context: Context): Intent =
    Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .setPackage(context.packageName)

fun openMainUi(context: Context) {
    context.startActivity(
        mainUiIntent(context).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        )
    )
}
