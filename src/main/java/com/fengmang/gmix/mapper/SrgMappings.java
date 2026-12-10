package com.fengmang.gmix.mapper;

import com.fengmang.gmix.core.GroovyMixinLog;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * The readable-to-obfuscated member table, built from the SRG map that
 * GroovyScript already ships.
 *
 * <p>
 * Scripts are written with readable names ({@code getX}, {@code distanceSq})
 * because that is how GroovyScript users already write code against Minecraft.
 * On a production client those members are {@code func_...}, so a mixin written
 * with the readable name would not match anything.
 *
 * <p>
 * <b>Scope.</b> Only Minecraft and Forge members are obfuscated. Classes from
 * other mods - {@code nc.multiblock.Multiblock}, for instance - keep their own
 * method and field names in production, so a mixin against a mod class needs no
 * remapping at all. That is why {@link #isRemappableOwner(String)} gates every
 * lookup: applying the SRG table to a mod class would corrupt names that are
 * already correct.
 */
public final class SrgMappings {

    /** Full SRG map for 1.12.2 stable_39, shipped inside GroovyScript. */
    private static final String MAPPINGS_RESOURCE = "/assets/groovyscript/mappings.srg";

    private static SrgMappings instance;

    /** {@code owner/readableName} -> obfuscated name. */
    private final Map<String, String> readableToObf = new HashMap<>();

    /** {@code owner/obfName} -> readable name. */
    private final Map<String, String> obfToReadable = new HashMap<>();

    private boolean loaded;

    private SrgMappings() {}

    public static synchronized SrgMappings get() {
        if (instance == null) instance = new SrgMappings();
        return instance;
    }

    /**
     * True when members of this class are obfuscated at runtime.
     *
     * <p>
     * Mod classes are never obfuscated, so remapping them would break working
     * names. Only the game and Forge are remapped.
     */
    public static boolean isRemappableOwner(String internalName) {
        if (internalName == null) return false;
        return internalName.startsWith("net/minecraft/") || internalName.startsWith("net/minecraftforge/");
    }

    private synchronized void ensureLoaded() {
        if (loaded) return;
        loaded = true;

        try (InputStream in = SrgMappings.class.getResourceAsStream(MAPPINGS_RESOURCE)) {
            if (in == null) {
                GroovyMixinLog.warn("SRG map {} is unavailable; Minecraft member names will not be remapped.", MAPPINGS_RESOURCE);
                return;
            }

            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("FD: ")) {
                    parse(line, 1, 2);
                } else if (line.startsWith("MD: ")) {
                    // MD: owner/obf (desc) owner/readable (desc) - descriptor is its own token.
                    parse(line, 1, 3);
                }
            }
            GroovyMixinLog.info("Loaded {} SRG member mappings.", readableToObf.size());
        } catch (Exception e) {
            GroovyMixinLog.error("Failed to read SRG mappings.", e);
        }
    }

    private void parse(String line, int obfIndex, int readableIndex) {
        String[] parts = line.split(" ");
        if (parts.length <= readableIndex) return;

        String obf = parts[obfIndex];
        String readable = parts[readableIndex];

        int obfSlash = obf.lastIndexOf('/');
        int readableSlash = readable.lastIndexOf('/');
        if (obfSlash < 0 || readableSlash < 0) return;

        String owner = readable.substring(0, readableSlash);
        String readableName = readable.substring(readableSlash + 1);
        String obfName = obf.substring(obfSlash + 1);

        if (readableName.equals(obfName)) return;

        readableToObf.putIfAbsent(owner + '/' + readableName, obfName);
        obfToReadable.putIfAbsent(owner + '/' + obfName, readableName);
    }

    /**
     * Obfuscated name for a readable member.
     *
     * @return the obfuscated name, or {@code null} when the member is not
     *         remappable or is unknown
     */
    public String obfuscated(String owner, String readableName) {
        if (!isRemappableOwner(owner)) return null;
        ensureLoaded();
        return readableToObf.get(owner + '/' + readableName);
    }

    /** Readable name for an obfuscated member, or {@code null} when unknown. */
    public String readable(String owner, String obfName) {
        ensureLoaded();
        return obfToReadable.get(owner + '/' + obfName);
    }

    /** True when the table was populated. */
    public boolean isAvailable() {
        ensureLoaded();
        return !readableToObf.isEmpty();
    }

    /** Number of loaded members, for diagnostics. */
    public int size() {
        ensureLoaded();
        return readableToObf.size();
    }

    /**
     * Whether member names in the running game are already readable.
     *
     * <p>
     * In a development environment they are, so no remapping may be applied -
     * doing so would rename correct names into nonsense.
     */
    public static boolean isDeobfuscatedEnvironment() {
        try {
            Class<?> handler = Class.forName("net.minecraftforge.fml.relauncher.FMLLaunchHandler");
            Object result = handler.getMethod("isDeobfuscatedEnvironment").invoke(null);
            return Boolean.TRUE.equals(result);
        } catch (Throwable t) {
            // Unknown: assume production, where remapping is required.
            return false;
        }
    }
}
