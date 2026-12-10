package com.fengmang.gmix.unlock.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Removes the {@code @GroovyBlacklist} half of the sandbox's access decision.
 *
 * <p>
 * Every {@code isValid} overload in {@code GroovySecurityManager} combines two
 * independent tests: a lookup in the banned collections, and a
 * {@code @GroovyBlacklist} annotation on the member. Emptying the collections
 * handles the first; the annotation is read from Groovy's per-class caches, which
 * cannot be invalidated reliably from outside, so it is answered here instead.
 *
 * <p>
 * Forcing these to report "valid" is exactly equivalent to the annotation being
 * absent. Overriding the decision methods also bypasses the banned-class path,
 * which is what stops {@code GrSMetaClassCreationHandle} from handing back a
 * {@code BlackListedMetaClass} that rejects every interaction.
 *
 * <p>
 * {@code isValidMethod} is deliberately left alone: it is the only check the
 * system command ban depends on, so overriding it would silently undo the one
 * restriction this feature promises to keep.
 *
 * <p>
 * {@code remap = false} because these are GroovyScript members, not Minecraft ones.
 */
@Mixin(value = com.cleanroommc.groovyscript.sandbox.security.GroovySecurityManager.class, remap = false)
public class GroovySecurityManagerMixin {

    /** Lets any reflective method through. */
    @Inject(method = "isValid(Ljava/lang/reflect/Method;)Z", at = @At("HEAD"), cancellable = true)
    private void allowMethod(CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(Boolean.TRUE);
    }

    /** Lets any Groovy meta-method through. */
    @Inject(method = "isValid(Lgroovy/lang/MetaMethod;)Z", at = @At("HEAD"), cancellable = true)
    private void allowMetaMethod(CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(Boolean.TRUE);
    }

    /** Lets any field through. */
    @Inject(method = "isValid(Ljava/lang/reflect/Field;)Z", at = @At("HEAD"), cancellable = true)
    private void allowField(CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(Boolean.TRUE);
    }

    /** Lets a class through at compile time. */
    @Inject(method = "isValid(Lorg/objectweb/asm/tree/ClassNode;)Z", at = @At("HEAD"), cancellable = true)
    private void allowClassNode(CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(Boolean.TRUE);
    }

    /** Lets a class through at runtime. */
    @Inject(method = "isValid(Ljava/lang/Class;)Z", at = @At("HEAD"), cancellable = true)
    private void allowClass(CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(Boolean.TRUE);
    }

    /** Reports every package as allowed. */
    @Inject(method = "isValidPackage(Ljava/lang/String;)Z", at = @At("HEAD"), cancellable = true)
    private void allowPackage(CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(Boolean.TRUE);
    }
}
