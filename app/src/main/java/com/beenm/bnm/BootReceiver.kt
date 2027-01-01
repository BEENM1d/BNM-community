package com.beenm.bnm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.beenm.bnm.core.BnmHost

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                // P2 / D5：设备开机 / 本包被替换 → app.boot（插件此时已装载）
                BnmHost.instanceOrNull()?.runtime?.onBootCompleted()
            }
        }
    }
}
