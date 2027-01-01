package com.beenm.bnm.plugins.bnm_engines

import android.app.AlertDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.view.View
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.beenm.bnm.core.BNM_PLUGIN_API_VERSION
import com.beenm.bnm.R
import com.beenm.bnm.core.BnmHost
import com.beenm.bnm.core.BnmOverlayPanel
import com.beenm.bnm.core.BnmOverlayPanelHost
import com.beenm.bnm.core.BnmPlugin
import com.beenm.bnm.core.BnmPluginContext
import com.beenm.bnm.core.BnmPluginManifest
import com.beenm.bnm.core.BnmOverridesImpl
import com.beenm.bnm.core.engines.BnmAssetEngine
import com.beenm.bnm.core.engines.BnmCompletionCandidate
import com.beenm.bnm.core.engines.BnmCompletionEngine
import com.beenm.bnm.core.engines.BnmCompletionResult
import com.beenm.bnm.core.engines.BnmDialogAction
import com.beenm.bnm.core.engines.BnmDialogEngine
import com.beenm.bnm.core.engines.BnmDialogHandle
import com.beenm.bnm.core.engines.BnmDialogRequest
import com.beenm.bnm.core.engines.BnmDialogResult
import com.beenm.bnm.core.engines.BnmEngineBridges
import com.beenm.bnm.core.engines.BnmEngineDefinitions
import com.beenm.bnm.core.engines.BnmJsonEditorContext
import com.beenm.bnm.core.engines.BnmNotificationSpec
import com.beenm.bnm.core.engines.BnmNotifyEngine
import com.beenm.bnm.core.engines.BnmOverlayPanelRenderer
import com.beenm.bnm.core.engines.BnmOverlayPanelRendererEngine
import com.beenm.bnm.core.engines.BnmSecurityEngine
import com.beenm.bnm.core.engines.BnmSecurityVerdict
import com.beenm.bnm.core.security.SecurityGuardImpl
import java.io.File
import java.io.InputStream

/**
 * P3 默认引擎提供方。
 *
 * 这里 **只包装现有实现**，不新增功能逻辑；每个 provider 都注册到
 * `engine.*` 服务 key，外部插件可以用 `ctx.provideOrOverride` 顶掉。
 */
object BnmEnginePlugin : BnmPlugin {
    override val manifest = BnmPluginManifest(
        id = "bnm.engines",
        name = "引擎 seams",
        version = "1.0.0",
        apiVersion = BNM_PLUGIN_API_VERSION,
        description = "补全 / 安全 / 面板 / 对话框 / 资源 / 通知 的通用引擎提供方"
    )

    private lateinit var host: BnmHost

    override fun install(ctx: BnmPluginContext) {
        host = ctx.host
        ctx.provide(BnmEngineDefinitions.completion.key, DefaultCompletionEngine)
        ctx.provide(BnmEngineDefinitions.security.key, DefaultSecurityEngine)
        ctx.provide(BnmEngineDefinitions.overlayPanelRenderers.key, RegistryPanelRendererEngine { host })
        ctx.provide(BnmEngineDefinitions.dialogs.key, AndroidDialogEngine)
        ctx.provide(BnmEngineDefinitions.assets.key, DefaultAssetEngine)
        ctx.provide(BnmEngineDefinitions.notify.key, AndroidNotifyEngine)
    }
}

private object DefaultCompletionEngine : BnmCompletionEngine {
    override fun complete(source: String): BnmCompletionResult =
        BnmEngineBridges.completion?.complete(source)
            ?: BnmCompletionResult(
                mode = com.beenm.bnm.core.engines.BnmCompletionMode.UNINITIALIZED,
                prompt = "",
                help = "",
                canFinish = false,
                candidates = emptyList()
            )

    override fun commandNameCandidates(part: String): List<BnmCompletionCandidate> =
        BnmEngineBridges.completion?.commandNameCandidates(part) ?: emptyList()

    override fun commandDescriptionForName(commandName: String): String =
        BnmEngineBridges.completion?.commandDescriptionForName(commandName).orEmpty()

    override fun findJsonEditorContext(source: String): BnmJsonEditorContext? =
        BnmEngineBridges.completion?.findJsonEditorContext(source)

    override fun shouldShowOver(source: String): Boolean =
        BnmEngineBridges.completion?.shouldShowOver(source) ?: false
}

private object DefaultSecurityEngine : BnmSecurityEngine {
    override fun evaluate(context: Context): BnmSecurityVerdict {
        val result = SecurityGuardImpl.evaluate(context)
        return BnmSecurityVerdict(result.blocked, result.code, result.detail)
    }

    override fun enforceRuntimeCoreOrCrash(context: Context, deepCheck: Boolean) =
        SecurityGuardImpl.enforceRuntimeCoreOrCrash(context, deepCheck)

    override fun enforceStartupIntegrityOrCrash(context: Context) =
        SecurityGuardImpl.enforceStartupIntegrityOrCrash(context)

    override fun enforceOrCrash(context: Context) = SecurityGuardImpl.enforceOrCrash(context)

    override fun startHeartbeat(context: Context) = SecurityGuardImpl.startIntegrityHeartbeat(context)
}

private class RegistryPanelRendererEngine(
    private val hostProvider: () -> BnmHost
) : BnmOverlayPanelRendererEngine {
    override fun renderers(): List<BnmOverlayPanelRenderer> =
        hostProvider().registries.overlayPanels.all()
            .filter { it.createView != null }
            .sortedWith(compareBy({ it.order }, { it.id }))
            .map { RegistryPanelRenderer(it) }
}

private class RegistryPanelRenderer(
    private val panel: BnmOverlayPanel
) : BnmOverlayPanelRenderer {
    override val id: String get() = panel.id
    override val label: String get() = panel.label
    override val prefValue: String get() = panel.prefValue
    override val order: Int get() = panel.order
    override val requires: List<String> get() = panel.requires

    override fun create(host: BnmOverlayPanelHost): View? =
        panel.createView?.invoke(host)

    override fun canRender(): Boolean = panel.createView != null
}

private object AndroidDialogEngine : BnmDialogEngine {
    override fun show(
        context: Context,
        request: BnmDialogRequest,
        onResult: (BnmDialogResult) -> Unit
    ): BnmDialogHandle {
        val builder = AlertDialog.Builder(context)
        if (request.title.isNotBlank()) builder.setTitle(request.title)
        if (request.message.isNotBlank()) builder.setMessage(request.message)
        if (request.items.isNotEmpty()) {
            builder.setItems(request.items.toTypedArray()) { _, index ->
                onResult(BnmDialogResult(BnmDialogAction.ITEM, index))
            }
        } else {
            builder.setPositiveButton(request.positive) { _, _ ->
                onResult(BnmDialogResult(BnmDialogAction.POSITIVE))
            }
            request.negative?.takeIf { it.isNotBlank() }?.let { text ->
                builder.setNegativeButton(text) { _, _ ->
                    onResult(BnmDialogResult(BnmDialogAction.NEGATIVE))
                }
            }
            request.neutral?.takeIf { it.isNotBlank() }?.let { text ->
                builder.setNeutralButton(text) { _, _ ->
                    onResult(BnmDialogResult(BnmDialogAction.NEUTRAL))
                }
            }
        }
        builder.setOnCancelListener {
            onResult(BnmDialogResult(BnmDialogAction.DISMISSED))
        }
        val dialog = builder.create()
        dialog.setCancelable(request.cancelable)
        dialog.show()
        return object : BnmDialogHandle {
            override fun dismiss() = runCatching { dialog.dismiss() }.let { }
        }
    }
}

private object DefaultAssetEngine : BnmAssetEngine {
    override fun rootDir(context: Context): File = BnmOverridesImpl.rootDir(context)

    override fun resolve(context: Context, path: String): File? = BnmOverridesImpl.assetFile(context, path)

    override fun open(context: Context, path: String): InputStream? = BnmOverridesImpl.asset(context, path)

    override fun readText(context: Context, path: String): String? = BnmOverridesImpl.assetText(context, path)

    override fun readBytes(context: Context, path: String): ByteArray? = BnmOverridesImpl.assetBytes(context, path)

    override fun writeText(context: Context, path: String, text: String): Boolean = runCatching {
        val file = File(BnmOverridesImpl.assetDir(context), path)
        file.parentFile?.mkdirs()
        file.writeText(text, Charsets.UTF_8)
        BnmOverridesImpl.invalidate()
        true
    }.getOrDefault(false)
}

private object AndroidNotifyEngine : BnmNotifyEngine {
    override fun toast(context: Context, message: String, long: Boolean) {
        val duration = if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
        runCatching { Toast.makeText(context, message, duration).show() }
    }

    override fun notify(context: Context, spec: BnmNotificationSpec) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                spec.channelId,
                spec.channelName,
                NotificationManager.IMPORTANCE_DEFAULT
            )
            manager.createNotificationChannel(channel)
        }
        val builder = NotificationCompat.Builder(context, spec.channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(spec.title)
            .setContentText(spec.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(spec.text))
            .setOngoing(spec.ongoing)
            .setOnlyAlertOnce(spec.onlyAlertOnce)
        if (spec.progress >= 0) {
            builder.setProgress(spec.progressMax, spec.progress, spec.progressMax <= 0)
        }
        manager.notify(spec.id, builder.build())
    }

    override fun cancel(context: Context, id: Int) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        manager.cancel(id)
    }
}
