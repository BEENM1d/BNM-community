package com.beenm.bnm.core.overlay

import org.json.JSONArray
import org.json.JSONObject

/**
 * 运行日志上传负载（从 OverlayService 搬出来的公共类型）。
 * 外迁的"提交客户端日志"弹窗需要它来展示条数/大小并提交。
 */
data class BnmRuntimeLogUploadPayload(
    val logs: JSONArray,
    val meta: JSONObject,
    val sizeBytes: Int
)
