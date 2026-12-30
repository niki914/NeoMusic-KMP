package com.niki914.neomusic.apple

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCClass
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.staticCFunction
import platform.CoreFoundation.CFRetain
import platform.objc.class_addMethod
import platform.objc.class_getSuperclass
import platform.objc.objc_getClass
import platform.objc.sel_registerName
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

@OptIn(ExperimentalForeignApi::class, ExperimentalAtomicApi::class)
private val kotlinNumberCopyFixInstalled = AtomicBoolean(false)

@OptIn(ExperimentalForeignApi::class)
private val kotlinNumberCopyWithZoneImp: CPointer<CFunction<() -> Unit>> = staticCFunction {
    self: COpaquePointer?,
    _: COpaquePointer?,
    _: COpaquePointer?,
    ->
    self?.let { CFRetain(it) }
}.reinterpret()

// WHY: Kotlin/Native 2.2.10 leaves KotlinNumber (NMCNumber) without copyWithZone:, so iOS 26/27 Foundation -[NSNumber copyWithZone:] returns __NSCFNumber instead of self and fails Swift dictionary key casts to NMCLong.
@OptIn(BetaInteropApi::class, ExperimentalForeignApi::class, ExperimentalAtomicApi::class)
internal fun installKotlinNumberCopyFix() {
    if (kotlinNumberCopyFixInstalled.load()) return
    val targetClass = (objc_getClass("NMCNumber") as? ObjCClass)
        ?: (objc_getClass("NMCLong") as? ObjCClass)?.let { class_getSuperclass(it) }
        ?: (objc_getClass("KotlinNumber") as? ObjCClass)
        ?: return
    val selector = sel_registerName("copyWithZone:") ?: return
    class_addMethod(targetClass, selector, kotlinNumberCopyWithZoneImp, "@@:^{_NSZone=}")
    kotlinNumberCopyFixInstalled.store(true)
}
