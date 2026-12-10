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
        // Recorded as a preference only. getGameDirectory() can resolve the
        // directory without this, because MixinBooter may call us first.
        Object location = data.get("mcLocation");
        if (location instanceof File) {
            gameDirectory = (File) location;
            GroovyMixinLog.debug("Game directory from injectData: {}", location);
        }
    }

    /**
     * Resolves the game directory.
     *
     * <p>
     * <b>The ordering trap this exists to avoid.</b> MixinBooter collects early
     * mixin loaders from its own {@code injectData}, and its {@code SortingIndex}
     * is lower than ours, so it asks {@link #getMixinConfigs()} <em>before</em>
     * our {@code injectData} has ever been called. Reading a field that only
     * {@code injectData} sets therefore sees {@code null} and reports "game
     * directory unknown" - which is exactly what happened in practice.
     *
     * <p>
     * FML publishes the same information globally, and it is populated during
     * launch, well before any core mod is asked for anything. That is the primary
     * source; {@code injectData} is kept only as a fallback for the case where
     * the global has not been built yet.
     */
    public static File getGameDirectory() {
        File known = gameDirectory;
        if (known != null) return known;

        File fromFml = readFmlInjectionData();
        if (fromFml != null) {
            gameDirectory = fromFml;
            GroovyMixinLog.debug("Resolved game directory from FML injection data: {}", fromFml);
            return fromFml;
        }

        File fromProperty = readUserDir();
        if (fromProperty != null) {
            gameDirectory = fromProperty;
            GroovyMixinLog.debug("Resolved game directory from user.dir: {}", fromProperty);
            return fromProperty;
        }

        return null;
    }

    /**
     * Reads {@code FMLInjectionData.data()[6]}, which is the minecraft home.
     *
     * <p>
     * Accessed reflectively and defensively: this runs during core-mod loading,
     * where a linkage error would be fatal to the whole launch, and the index has
     * been stable for the entire lifetime of 1.12.2.
     */
    @SuppressWarnings("unchecked")
    private static File readFmlInjectionData() {
        try {
            Class<?> type = Class.forName("net.minecraftforge.fml.relauncher.FMLInjectionData");
            java.lang.reflect.Method data = type.getMethod("data");
            Object[] values = (Object[]) data.invoke(null);
            if (values != null && values.length > 6 && values[6] instanceof File) {
                return (File) values[6];
            }
        } catch (Throwable t) {
            GroovyMixinLog.debug("Could not read FMLInjectionData: {}", t.toString());
        }
        return null;
    }

    /** Last resort: the working directory a launcher normally sets to the game dir. */
    private static File readUserDir() {
        try {
            String value = System.getProperty("user.dir");
            if (value == null) return null;
            File directory = new File(value);
            // Only trust it when it actually looks like a game directory, so we do
            // not silently compile mixins against an unrelated working directory.
            if (new File(directory, "mods").isDirectory() || new File(directory, "config").isDirectory()) {
                return directory;
            }
        } catch (Throwable t) {
            GroovyMixinLog.debug("Could not read user.dir: {}", t.toString());
        }
        return null;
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
        // Resolved on demand rather than read from the field: see getGameDirectory()
        // for why the field can still be null at this point.
        File directory = getGameDirectory();
        if (directory == null) {
            GroovyMixinLog.warn("Could not determine the game directory, so script mixins cannot be loaded. "
                    + "This is unexpected - please report it with your launch log.");
            return Collections.emptyList();
        }

        try {
            MixinRegistrar registrar = new MixinRegistrar(directory);

            // The unlock request is read here, before any script runs, because
            // only the scripts themselves can ask for it and they run later.
            SandboxUnlock.detectRequest(directory);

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
}
