import com.fengmang.gmix.target.TestTarget

import org.spongepowered.asm.mixin.Mixin
import org.spongepowered.asm.mixin.injection.At
import org.spongepowered.asm.mixin.injection.Inject
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable

@Mixin(TestTarget.class)
abstract class ScriptTestMixin {

    @Inject(method = "work", at = @At("HEAD"), cancellable = true)
    protected void onWork(CallbackInfoReturnable<String> cir) {
        cir.setReturnValue("script-mixin-ran")
    }
}