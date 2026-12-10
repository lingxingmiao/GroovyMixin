package com.fengmang.gmix.core;

import net.minecraft.launchwrapper.Launch;

import java.lang.reflect.Method;

/**
 * Turns a deobfuscated class name into something readable on disk.
 *
 * <p>
 * <b>Why this is needed.</b> A script refers to {@code net.minecraft.world.World}
 * because that is the name it can read and write. On a production 1.12.2 client
 * that file does not exist: Minecraft is shipped obfuscated, and FML renames
 * classes to their readable form <em>while loading them</em>. So asking the disk
 * for {@code net/minecraft/world/World.class} finds nothing, and a compiler that
 * needs the class to resolve a signature fails with
 * "unable to configure ... due to missing dependency".
 *
 * <p>
 * FML keeps the translation table for exactly this purpose. {@code unmap} maps a
 * readable name back to the on-disk name, which is what lets the compiler read the
 * real bytes.
 *
 * <p>
 * Everything here is reflective and failure-tolerant on purpose: this runs during
 * core-mod loading, where a hard linkage error would abort the launch, and the
 * mapper is a Forge internal whose shape is not guaranteed.
 */
public final class NameRemapper {

    /** {@code map}/{@code unmap} live on FMLDeobfuscatingRemapper in Forge. */
    private static final String REMAPPER_CLASS =
            "net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper";

    private static volatile boolean lookedUp;
    private static volatile Object remapper;
    private static volatile Method unmapMethod;

    private NameRemapper() {}

    /** Whether readable names currently differ from on-disk names. */
    private static final boolean PRODUCTION = detectProduction();

    private static boolean detectProduction() {
        try {
            Class<?> handler = Class.forName("net.minecraftforge.fml.relauncher.FMLLaunchHandler");
            Object deobf = handler.getMethod("isDeobfuscatedEnvironment").invoke(null);
            return !Boolean.TRUE.equals(deobf);
        } catch (Throwable t) {
            // Unknown: assume production, where the remap is required.
            return true;
        }
    }

    /** Looks the remapper up once, tolerating every failure mode. */
    private static void resolve() {
        if (lookedUp) return;
        lookedUp = true;

        if (!PRODUCTION) {
            GroovyMixinLog.debug("Development environment: class names need no remapping.");
            return;
        }

        try {
            Class<?> type = Class.forName(REMAPPER_CLASS);
            remapper = type.getField("INSTANCE").get(null);
            unmapMethod = type.getMethod("unmap", String.class);
        } catch (Throwable t) {
            GroovyMixinLog.warn("Could not reach FML's deobfuscating remapper ({}); "
                    + "classes that Minecraft ships obfuscated may fail to resolve.", t.toString());
        }
    }

    /**
     * Converts a readable internal name to the name the class file is stored under.
     *
     * @param internalName e.g. {@code net/minecraft/world/World}
     * @return the on-disk name, or the input unchanged when no mapping applies
     */
    public static String toOnDiskName(String internalName) {
        resolve();
        if (remapper == null || unmapMethod == null) return internalName;
        if (!internalName.startsWith("net/minecraft/") && !internalName.startsWith("net/minecraftforge/")) {
            return internalName;
        }

        try {
            Object mapped = unmapMethod.invoke(remapper, internalName);
            if (mapped instanceof String && !((String) mapped).isEmpty()) {
                return (String) mapped;
            }
        } catch (Throwable t) {
            GroovyMixinLog.debug("unmap({}) failed: {}", internalName, t.toString());
        }
        return internalName;
    }

    /**
     * Reads class bytes for a readable name, trying the on-disk name when the
     * readable one yields nothing.
     *
     * @return the bytes, or {@code null} when neither name resolves
     */
    public static byte[] readBytes(String internalName) {
        byte[] direct = readRaw(internalName);
        if (direct != null) return direct;

        String onDisk = toOnDiskName(internalName);
        if (onDisk.equals(internalName)) return null;

        byte[] remapped = readRaw(onDisk);
        if (remapped != null && !remapped.equals(direct)) {
            GroovyMixinLog.debug("Resolved {} via its obfuscated name {}.", internalName, onDisk);
        }
        return remapped;
    }

    /**
     * Fetches class bytes from the launch loader.
     *
     * <p>
     * The loader serves these straight from disk resources, so this is the only
     * view available before the class has been defined.
     */
    private static byte[] readRaw(String internalName) {
        try {
            Object classLoader = Launch.classLoader;
            if (classLoader == null) return null;
            Method getClassBytes = classLoader.getClass().getMethod("getClassBytes", String.class);
            byte[] bytes = (byte[]) getClassBytes.invoke(classLoader, internalName.replace('/', '.'));
            return bytes;
        } catch (Throwable t) {
            // A missing class is the common case here, not an error.
            return null;
        }
    }
}
