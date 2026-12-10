package com.fengmang.gmix;

import com.fengmang.gmix.core.GroovyMixinCore;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;

/**
 * Mod entry point.
 *
 * <p>
 * The actual work happens in {@link GroovyMixinCore} during core-mod loading,
 * long before this class is touched. This exists so the mod is a proper FML mod:
 * it appears in the mod list, its metadata is recognised, and a pack author can
 * tell whether it loaded at all.
 *
 * <p>
 * That matters more than it sounds. A mixin whose config never registered fails
 * by doing nothing, so "is this mod even present" is the first question when a
 * script appears not to work. Being listed answers it immediately.
 */
@Mod(
        modid = GroovyMixin.MOD_ID,
        name = GroovyMixin.MOD_NAME,
        version = GroovyMixin.VERSION,
        acceptableRemoteVersions = "*",
        dependencies = "required-after:mixinbooter@[10.0,);after:groovyscript")
public class GroovyMixin {

    public static final String MOD_ID = "groovymixin";
    public static final String MOD_NAME = "Groovy Mixin";
    public static final String VERSION = "1.0.0";

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        // The mixins have already made the decision methods permissive by this
        // point. What is left is the collections the sandbox consults for name
        // based lookups; clearing them here catches the classes GroovyScript
        // loaded during its own preInit, which the core-mod-time pass could not see.
        if (com.fengmang.gmix.core.SandboxUnlock.isRequested()) {
            com.fengmang.gmix.unlock.SandboxUnlockHook.apply();
        }

        int count = GroovyMixinCore.getGeneratedConfigs().size();
        if (count == 0) {
            com.fengmang.gmix.core.GroovyMixinLog.info(
                    "{} loaded, but no mixin scripts were registered. Put scripts with a @Mixin annotation in groovy/mixins/.",
                    MOD_NAME);
        } else {
            com.fengmang.gmix.core.GroovyMixinLog.info("{} loaded with {} script mixin config(s) active.",
                    MOD_NAME, count);
        }

        if (com.fengmang.gmix.core.SandboxUnlock.isRequested()) {
            com.fengmang.gmix.core.GroovyMixinLog.info("GroovyScript sandbox status: {}",
                    com.fengmang.gmix.unlock.SandboxUnlockApi.sandboxStatus());
        }
    }
}
