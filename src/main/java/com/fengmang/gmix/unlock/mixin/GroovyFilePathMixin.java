package com.fengmang.gmix.unlock.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Opens file access to any path.
 *
 * <p>
 * GroovyScript rewrites {@code new File(...)} inside scripts into its own
 * {@code GroovyFile} and then refuses every path outside the game directory. The
 * refusal is centralised in {@code isPathAccessible}, which {@code GroovyFile}
 * consults to decide whether an instance is usable, plus {@code canExecute},
 * which is the only other permission hard-coded to {@code false}.
 *
 * <p>
 * Rewriting those two is enough: every read, write, list and delete path in
 * {@code GroovyFile} funnels through {@code checkAccessible()}, so nothing else
 * needs touching.
 *
 * <p>
 * {@code remap = false} on the mixin because GroovyScript is a mod, not
 * Minecraft, so its names are never obfuscated.
 */
@Mixin(value = com.cleanroommc.groovyscript.helper.GroovyFile.class, remap = false)
public class GroovyFilePathMixin {

    /**
     * Reports every path as accessible.
     *
     * @param path the path being tested
     * @param cir  callback used to override the original verdict
     */
    @Inject(method = "isPathAccessible", at = @At("HEAD"), cancellable = true)
    private static void unlockAnyPath(String path, CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(Boolean.TRUE);
    }

    /**
     * Allows the execute-bit query.
     *
     * <p>
     * The original returns {@code false} unconditionally, so a script cannot even
     * ask whether a file is runnable. This does not grant the ability to run
     * anything: execution still has to go through a process API, and those stay
     * blocked.
     */
    @Inject(method = "canExecute", at = @At("HEAD"), cancellable = true)
    private void unlockCanExecute(CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(Boolean.TRUE);
    }
}
