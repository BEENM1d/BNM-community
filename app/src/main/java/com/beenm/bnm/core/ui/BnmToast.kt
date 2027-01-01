package com.beenm.bnm.core.ui

import android.content.Context
import android.widget.Toast
import com.beenm.bnm.core.BnmHost

/**
 * 宿主统一气泡提示（内核契约层）。
 *
 * 放在 core 而不是某个插件里，是为了让「任何插件都能用」：
 * 插件只需要 `import com.beenm.bnm.core.ui.toast`，
 * 不必依赖壳层插件（activityruntime）是否启用，也就不会因为禁用某个插件而崩。
 *
 * 需要自定义提示样式的插件可以自己在插件里注册提示实现，
 * 这里保留一个最小可用的默认实现。
 */
fun toast(context: Context, message: String, long: Boolean = false) {
    val engine = BnmHost.instanceOrNull()?.engines?.notifyOrNull()
    if (engine != null) {
        engine.toast(context, message, long)
        return
    }
    Toast.makeText(context, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
}
