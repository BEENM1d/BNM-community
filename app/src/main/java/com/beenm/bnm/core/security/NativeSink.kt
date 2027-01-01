package com.beenm.bnm.core.security

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
annotation class NativeSink(val group: String = "security")
