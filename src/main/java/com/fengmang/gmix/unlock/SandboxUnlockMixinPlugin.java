package com.fengmang.gmix.unlock;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.io.File;
import java.util.List;
import java.util.Set;

/**
 * Applies the sandbox-unlock mixins only when a pack asked for them.
 *
 * <p>
 * A mixin config cannot carry a condition, so the decision is made here. Refusing
 * leaves the target completely untouched, which keeps a pack that never asked for
 * an unlock identical to one running without this mod.
 *
 * <p>
 * <b>This class is deliberately self-contained.</b> MixinBooter loads mixin config
 * plugins through its own isolated loader, where this mod's other classes are not
 * always visible. An earlier version called into them, and the resulting linkage
 * failure made Mixin drop the whole config - reported only as
 * {@code Prepared 0 mixins}, with no hint of the cause. It therefore references
 * nothing but the JDK and the Mixin API: the request is re-read from disk, and
 * logging goes to standard out.
 *
 * <p>
 * Because the decision is made before any script runs, an unlock requested by a
 * script only takes effect from the next launch.
 */
public class SandboxUnlockMixinPlugin implements IMixinConfigPlugin {

    /** Where a persisted unlock request lives, relative to the game directory. */
    private static final String REQUEST_PATH = "config/groovymixin/unlock_sandbox.txt";

    private boolean enabled;

    @Override
    public void onLoad(String mixinPackage) {
        try {
            enabled = requested() && groovyScriptReachable();
        } catch (Throwable t) {
            enabled = false;
            report("could not decide whether to unlock: " + t);
        }

        if (enabled) {
            report("sandbox unlock enabled");
        } else if (requestedQuietly()) {
            report("sandbox unlock was requested but is disabled for this launch");
        }
    }

    /**
     * Whether a pack asked for the unlock.
     *
     * <p>
     * Read from disk rather than from memory on purpose: the flag set by the core
     * mod lives in another loader and can be invisible from here, whereas the file
     * is the durable record of the request.
     */
    private boolean requested() {
        StringBuilder tried = new StringBuilder();
        for (String base : baseDirectories()) {
            if (base == null) {
                tried.append("[null] ");
                continue;
            }
            try {
                File file = new File(base, REQUEST_PATH);
                tried.append(file.getPath()).append('=').append(file.isFile()).append(' ');
                if (file.isFile()) {
                    report("unlock request found at " + file.getPath());
                    return true;
                }
            } catch (Throwable t) {
                tried.append(base).append("=error(").append(t).append(") ");
            }
        }

        report("no request file; checked: " + tried);
        if (requestedNearScripts()) return true;
        return scriptMentionsUnlock();
    }

    /** Candidate game directories, most reliable first. */
    private String[] baseDirectories() {
        return new String[] {
                System.getProperty("gmix.gameDir"),
                System.getProperty("user.dir"),
        };
    }

    /**
     * Whether a request file sits next to a groovy script tree.
     *
     * <p>
     * The working directory is the game directory in a real launch, but not in
     * every harness or launcher wrapper. Walking up from a known script directory
     * covers that case without trusting a property, which is not shared across
     * class loaders.
     */
    private boolean requestedNearScripts() {
        String[] bases = baseDirectories();
        for (String base : bases) {
            if (base == null) continue;
            File current = new File(base).getAbsoluteFile();
            for (int depth = 0; depth < 4 && current != null; depth++) {
                if (new File(current, "groovy").isDirectory()) {
                    File file = new File(current, REQUEST_PATH);
                    if (file.isFile()) {
                        report("unlock request found at " + file.getPath());
                        return true;
                    }
                }
                current = current.getParentFile();
            }
        }
        return false;
    }

    private boolean requestedQuietly() {
        try {
            return requested();
        } catch (Throwable t) {
            return false;
        }
    }

    /** Looks for the request in the scripts, tolerating any absence. */
    private boolean scriptMentionsUnlock() {
        String base = System.getProperty("gmix.gameDir");
        if (base == null) base = System.getProperty("user.dir");
        if (base == null) return false;

        return containsRequest(new File(base, "groovy"));
    }

    private boolean containsRequest(File directory) {
        File[] children = directory.listFiles();
        if (children == null) return false;

        for (File child : children) {
            if (child.isDirectory()) {
                if (containsRequest(child)) return true;
                continue;
            }
            if (!isScript(child.getName())) continue;

            try {
                String text = new String(java.nio.file.Files.readAllBytes(child.toPath()),
                        java.nio.charset.StandardCharsets.UTF_8);
                if (text.replaceAll("\\s+", "").contains("unlockSandbox(")) return true;
            } catch (Throwable ignored) {
                // an unreadable script simply does not request anything
            }
        }
        return false;
    }

    private static boolean isScript(String name) {
        return name.endsWith(".groovy") || name.endsWith(".gvy") || name.endsWith(".gy") || name.endsWith(".gsh");
    }

    /**
     * Whether GroovyScript's classes can actually be resolved.
     *
     * <p>
     * The config names mixins whose {@code @Mixin} target is a GroovyScript class.
     * If GroovyScript is missing, resolving them fails; checking first turns that
     * into one clear line instead of an obscure Mixin error.
     */
    private boolean groovyScriptReachable() {
        String probe = "com.cleanroommc" + ".groovyscript" + ".helper.GroovyFile";
        try {
            Class.forName(probe, false, getClass().getClassLoader());
            return true;
        } catch (Throwable t) {
            report("GroovyScript not reachable from the mixin plugin: " + t);
            return false;
        }
    }

    /** Logs without depending on this mod's logging classes. */
    private static void report(String message) {
        try {
            System.out.println("[GroovyMixin] " + message);
        } catch (Throwable ignored) {
            // nothing more can be done
        }
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return enabled;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
        // no cross-config coordination needed
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        // nothing to adjust before applying
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        // nothing to adjust after applying
    }
}
