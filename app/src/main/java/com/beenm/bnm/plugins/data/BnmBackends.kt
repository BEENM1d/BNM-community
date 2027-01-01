package com.beenm.bnm.plugins.data

import com.beenm.bnm.core.BnmBackendContribution
import com.beenm.bnm.core.BnmHost


/**
 * 后端接口地址统一从插件注册表取，没插件给就退回代码里的默认值。
 * 这样"换后端/自建后端"可以做成插件，而不用改代码。
 */
object BnmBackends {

    fun baseUrl(kind: String, defaultUrl: String): String {
        val candidates = BnmHost.instanceOrNull()?.registries?.backends?.all().orEmpty()
        return candidates.firstOrNull { it.kind == kind && it.baseUrl.isNotBlank() }?.baseUrl ?: defaultUrl
    }

    fun commandLibraryUrl(defaultUrl: String): String =
        baseUrl(BnmBackendContribution.KIND_COMMAND_LIBRARY, defaultUrl)

    fun bctLibraryUrl(defaultUrl: String): String =
        baseUrl(BnmBackendContribution.KIND_BCT_LIBRARY, defaultUrl)

    fun updateUrl(defaultUrl: String): String =
        baseUrl(BnmBackendContribution.KIND_UPDATE, defaultUrl)

    fun aiUrl(defaultUrl: String): String =
        baseUrl(BnmBackendContribution.KIND_AI, defaultUrl)
}
