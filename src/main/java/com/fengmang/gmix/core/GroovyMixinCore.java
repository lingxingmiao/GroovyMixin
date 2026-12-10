package com.fengmang.gmix.core;

import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;
import zone.rong.mixinbooter.IEarlyMixinLoader;

import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Core mod entry point.
 *
 * <p>
 * Mixin only applies a configuration whose classes it can already see, and it
 * decides what it can see during early launch. That makes timing the whole
 * problem: scripts have to be compiled and registered <em>before</em> Mixin
 * finishes collecting configs, but after the game directory is known.
 *
 * <p>
 * MixinBooter's {@link IEarlyMixinLoader} runs at exactly the right moment - and
 * after MixinBooter has itself initialised. This class compiles the scripts
 * there, then reports the generated config names so MixinBooter queues them with
 * Mixin.
 *
 * <p>
 * A low sorting index makes this core mod load late among core mods, which keeps
 * it after MixinBooter; registering a config before Mixin exists would be lost.
 */
@IFMLLoadingPlugin.Name("GroovyMixin")
@IFMLLoadingPlugin.SortingIndex(1000)
@IFMLLoadingPlugin.MCVersion("1.12.2")
public class GroovyMixinCore implements IFMLLoadingPlugin, IEarlyMixinLoader {

    /** Configs produced by this launch, filled in while loading. */
    private static volatile List<String> generatedConfigs = Collections.emptyList();

    private static volatile File gameDirectory;

    @Override
    public String[] getASMTransformerClass() {
        return new String[0];
    }

    @Override
    public String getModContainerClass() {
        return null;
    }

    @Override
    public String getSetupClass() {
        return null;
    }

    @Override
    public void injectData(Map<String, Object> data) {
        Object location = data.get("mcLocation");
        if (location instanceof File) {
            gameDirectory = (File) location;
        }
    }

    @Override
    public String getAccessTransformerClass() {
        return null;
    }

    /**
     * Runs before Mixin finalises its config list.
     *
     * <p>
     * MixinBooter treats an empty list as "this loader has nothing to do" and
     * skips {@link #onMixinConfigQueued} for it entirely, so this must never
     * return empty when a script could still need work done there.
     */
    @Override
    public List<String> getMixinConfigs() {
        if (gameDirectory == null) {
            GroovyMixinLog.warn("Game directory unknown; script mixins cannot be loaded.");
            return Collections.emptyList();
        }

        try {
            MixinRegistrar registrar = new MixinRegistrar(gameDirectory);

            // The unlock request is read here, before any script runs, because
            // only the scripts themselves can ask for it and they run later.
            SandboxUnlock.detectRequest(gameDirectory);

            int count = registrar.registerAll();

            // A mixin config may never be empty, so an unlock-only request still
            // needs one queued config to reach the post-queue hook.
            if (count == 0 && SandboxUnlock.isRequested()) {
                registrar.registerPlaceholder(SandboxUnlock.PLACEHOLDER_CONFIG);
                generatedConfigs = registrar.getRegisteredConfigNames();
                return generatedConfigs;
            }

            if (count == 0) return Collections.emptyList();

            generatedConfigs = registrar.getRegisteredConfigNames();
            return generatedConfigs;
        } catch (Throwable t) {
            // Never let a bad script stop the game from starting: a pack without
            // working mixins is far better than a pack that will not boot.
            GroovyMixinLog.error("Script mixin registration failed; continuing without script mixins.", t);
            return Collections.emptyList();
        }
    }

    /**
     * Called by MixinBooter once our mixin configurations are queued.
     *
     * <p>
     * This is the only hook that reaches us after Mixin's config list exists but
     * before any game class is transformed, which is exactly the window an
     * unlock has to run in. A mixin config can never be empty, so the
     * registration step always queues at least one placeholder config and this
     * hook is therefore always reached when a script asked for an unlock.
     */
    @Override
    public void onMixinConfigQueued(String mixinConfig) {
        if (!SandboxUnlock.isRequested()) return;
        try {
            com.fengmang.gmix.unlock.SandboxUnlockHook.apply();
        } catch (Throwable t) {
            GroovyMixinLog.error("Sandbox unlock failed.", t);
        }
    }

    /** Configs registered during this launch, for diagnostics. */
    public static List<String> getGeneratedConfigs() {
        return generatedConfigs;
    }

    /** Game directory as reported to core mods. */
    public static File getGameDirectory() {
        return gameDirectory;
    }
}
