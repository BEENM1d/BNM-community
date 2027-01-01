package com.beenm.bnm.core.kernel

/**
 * 能力 seam 的「定义」角色。
 *
 * 一个可替换能力必须三件套齐全，缺一不算 seam：
 *   1) Definition —— 本类：稳定 key + 接口 + apiVersion；
 *   2) Provider  —— 谁来实现（ctx.provide）；
 *   3) Consumer  —— 谁只认 key 去取（ctx.service / ctx.inject），且不 import 具体实现。
 *
 * 只有三件套齐了，"换一个提供方就换掉整个能力"才成立。
 */
data class BnmServiceDefinition<T : Any>(
    val key: String,
    val apiVersion: Int = 1,
    val description: String = ""
)
