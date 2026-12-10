package com.fengmang.gmix.script;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

/**
 * Rewrites a class so its own name matches the one being requested.
 *
 * <p>
 * <b>The problem this solves.</b> On a production client, Minecraft's class files
 * are stored under obfuscated names. To let the compiler resolve a signature that
 * mentions {@code net.minecraft.world.World}, those bytes have to be read under
 * their obfuscated name - but {@code defineClass} rejects bytes whose internal
 * name differs from the requested name, failing with {@code NoClassDefFoundError:
 * ... (wrong name: ...)}.
 *
 * <p>
 * Renaming the class inside its own bytes removes that mismatch. Only the class's
 * <em>own</em> name is rewritten, not its references: those still point at the
 * real types the game has loaded, so nothing else has to move.
 *
 * <p>
 * This is only ever used to give the compiler something to type-check against. The
 * classes created this way live in this loader's private namespace and are never
 * handed to the game.
 */
public final class ClassByteRenamer {

    private ClassByteRenamer() {}

    /**
     * Renames a class inside its bytes to the requested internal name.
     *
     * @param bytes        class bytes, possibly carrying a different internal name
     * @param internalName the internal name the class must present
     * @return the original bytes when no rename is needed, otherwise renamed bytes
     */
    public static byte[] renameTo(byte[] bytes, String binaryName) {
        String requested = binaryName.replace('.', '/');

        String actual;
        try {
            actual = new ClassReader(bytes).getClassName();
        } catch (Throwable t) {
            return bytes;
        }

        if (requested.equals(actual)) return bytes;

        try {
            ClassReader reader = new ClassReader(bytes);
            // COMPUTE_MAXS is enough: the structure is unchanged, only a name is
            // substituted, and frames still describe the same shapes.
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            reader.accept(new ClassRemapper(writer, new OwnNameRemapper(actual, requested)), 0);
            return writer.toByteArray();
        } catch (Throwable t) {
            // Falling back to the original bytes leaves the previous behaviour
            // (a clear "wrong name" error) rather than hiding the problem.
            return bytes;
        }
    }

    /** Remaps only the class's own name, leaving every reference untouched. */
    private static final class OwnNameRemapper extends Remapper {

        private final String from;
        private final String to;

        OwnNameRemapper(String from, String to) {
            this.from = from;
            this.to = to;
        }

        @Override
        public String map(String internalName) {
            return from.equals(internalName) ? to : internalName;
        }
    }
}
