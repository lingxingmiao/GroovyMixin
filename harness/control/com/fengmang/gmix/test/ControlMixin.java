package com.fengmang.gmix.test;

import com.fengmang.gmix.target.TestTarget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A plain-Java mixin used as the control case.
 *
 * <p>
 * If Mixin can apply this class to the target but not the script-generated one,
 * the problem is in the script pipeline. If neither applies, the problem is the
 * test setup. Keeping a known-good reference makes that distinction obvious.
 */
@Mixin(TestTarget.class)
public abstract class ControlMixin {

    @Inject(method = "work", at = @At("HEAD"), cancellable = true)
    private void onWork(CallbackInfoReturnable<String> cir) {
        cir.setReturnValue("control-mixin-ran");
    }
}
