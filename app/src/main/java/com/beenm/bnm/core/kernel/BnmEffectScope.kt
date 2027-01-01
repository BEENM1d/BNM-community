package com.beenm.bnm.core.kernel

/**
 * 旧名保留：[BnmEffectScope] 就是 [BnmFiber]（对齐 Cordis 后统一叫 Fiber）。
 *
 * 当初只做"可逆副作用"，现在这一类东西按 Cordis 的语义扩成了 Fiber
 * （状态机 + DisposableList + reload）。历史调用点不用改，新代码请直接写 BnmFiber。
 */
typealias BnmEffectScope = BnmFiber
