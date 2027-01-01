package com.beenm.bnm

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.beenm.bnm.core.BnmActivityRootSlot
import com.beenm.bnm.core.BnmHost
import com.beenm.bnm.core.PREFS_NAME
import com.beenm.bnm.core.CrashLogCapture
import com.beenm.bnm.core.handles.BnmAppRuntime
import java.io.File

class MainActivity : ComponentActivity() {
    private lateinit var prefs: SharedPreferences
    private var launchIntentForUi by mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLogCapture.markStage("activity_oncreate")
        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        launchIntentForUi = intent
        // 只在「全新启动」时执行外部 intent 的副作用：Activity 重建（旋转 / 换主题 /
        // 从后台被重进）时 savedInstanceState 非空，而 intent 里还留着上次的 extra，
        // 再跑一遍会把切 profile、导入配置、建插件骨架这类有副作用的入口重复执行。
        if (savedInstanceState == null) handleExternalLaunchIntent(intent)
        enableEdgeToEdge()
        CrashLogCapture.markStage("activity_setcontent")
        setContent {
            BnmActivityRootSlot(
                activity = this@MainActivity,
                prefs = prefs,
                externalLaunchIntent = launchIntentForUi,
                onExternalLaunchIntentConsumed = { launchIntentForUi = null }
            )
        }
        if (intent?.getBooleanExtra("extra_dump_activity_bitmap", false) == true) {
            window.decorView.postDelayed({
                val view = window.decorView
                if (view.width > 0 && view.height > 0) {
                    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                    view.draw(Canvas(bitmap))
                    File(filesDir, "activity_dump.png").outputStream().use { stream ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                    }
                    bitmap.recycle()
                }
            }, 1800L)
        }
    }

    /**
     * P2：权限结果转发给句柄（android.permissions）。宿主只转发，不认任何具体权限。
     */
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        BnmAppRuntime.instanceOrNull()?.onPermissionResult(requestCode, permissions, grantResults)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        launchIntentForUi = intent
        handleExternalLaunchIntent(intent)
    }

    /**
     * 外部 intent 入口：宿主不再自己认 extra，一律交给插件注册的 intent.entries。
     * 谁认领谁处理（返回 true 即结束），宿主里不留任何功能分支。
     */
    private fun handleExternalLaunchIntent(intent: Intent?) {
        if (intent == null) return
        val entries = BnmHost.instanceOrNull()?.registries?.intentEntries?.all().orEmpty()
        for (entry in entries) {
            val handled = runCatching { entry.handle(this, intent, prefs) }.getOrDefault(false)
            if (handled) return
        }
    }
}

// 页面不再是硬编码枚举：所有页面都由插件注册表提供（见 core/BnmRegistries + plugins/）。
// 内置插件注册的 route id 常量集中在 plugins/bridge/BnmShellBridge.kt 的 BnmHostRoutes。

