package com.beenm.bnm.core.kernel

/**
 * 域（对标 Cordis `ctx.isolate(name, label?)` 里的 `ctx[isolate]` 原型链）。
 *
 * 一张 BnmRealm 就是 ctx 上的一张「服务名 → 实现槽位」表：
 *   - [name] 这张表的身份（调试/自省用）；
 *   - [parent] 上一张表（查找时逐级往上看，和 JS 原型链一致）；
 *   - [isolateName] / [isolateLabel] 本域**只隔离这一个服务名** —— 其它服务照旧往上找。
 *
 * 因此 `ctx.isolate("tools")` 之后：`ctx.tools` 是本域的实现，
 * 而 `ctx.render` 仍然落在父域（与 Cordis 逐微粒一致：隔离是按服务名生效的，不是整张表换掉）。
 *
 * 实现槽位（symbol）的算法见 [BnmServices.symbolOf]：本域隔离了该名字 → `iso:<label>:<name>`，
 * 否则用全局默认槽位 `svc:<name>`。
 */
class BnmRealm(
    val name: String,
    val parent: BnmRealm? = null,
    val isolateName: String? = null,
    val isolateLabel: String? = null
) {
    /** 自省：本域 → 根域（近 → 远）。 */
    fun chain(): List<BnmRealm> {
        val out = ArrayList<BnmRealm>(4)
        var cursor: BnmRealm? = this
        while (cursor != null) {
            out += cursor
            cursor = cursor.parent
        }
        return out
    }

    /** 自省：链上被隔离过的服务名（近 → 远，去重）。 */
    fun isolatedNames(): List<String> = chain().mapNotNull { it.isolateName }.distinct()

    /** 本域上的服务名是否被隔离（即不看父域）。 */
    fun isolates(key: String): Boolean = chain().any { it.isolateName == key }

    override fun toString(): String = if (parent == null) "realm(root)" else "realm(" + name + ")"

    companion object {
        /** 根域：没 isolate 过的服务都落在它上面。 */
        val ROOT: BnmRealm = BnmRealm("root")
    }
}
