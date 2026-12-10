package com.fengmang.gmix.script;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * An isolated class loader that gives the Groovy compiler something to type-check
 * against without disturbing Mixin.
 *
 * <p>
 * <b>Why this exists.</b> A script writing {@code @Mixin(Multiblock.class)} needs
 * {@code nc.multiblock.Multiblock} to resolve at compile time. The obvious way -
 * letting the normal loader resolve it - is the one thing that must not happen:
 * once the target class is <em>defined</em>, Mixin can no longer transform it and
 * the mixin silently does nothing.
 *
 * <p>
 * <b>How it is safe.</b> This loader defines its own private copies of the game
 * and mod classes. Mixin operates on the classes owned by Launch's loader, which
 * is a completely separate namespace, so the copies here are never transformed
 * and never handed to the game. They exist only for the compiler: the generated
 * bytecode refers to types by name (never by {@code Class} object), so nothing
 * from this loader leaks into the mixin it produces.
 *
 * <p>
 * Unlike a hand-written stub, these copies carry the exact real signatures, so
 * calls like {@code BlockPos.compareTo(...)} type-check correctly.
 */
public final class CompileClassLoader extends ClassLoader {

    /** Prefixes never defined here; the shared runtime or the JDK must own them. */
    private static final String[] DELEGATED_PREFIXES = {
            "java.",
            "javax.",
            "jdk.",
            "sun.",
            "groovy.",
            "org.codehaus.groovy.",
            "org.apache.groovy.",
            "groovyjarjar",
            "org.objectweb.asm.",
            "org.spongepowered.asm.",
            "com.fengmang.gmix.",
    };

    private final ClassLoader runtime;
    private final ByteSource source;
    private final Set<File> extraRoots;
    private final Map<String, Class<?>> defined = new ConcurrentHashMap<>();

    /** Where real class bytes come from. */
    public interface ByteSource {

        /** Raw bytes for a binary class name, or {@code null} when unknown. */
        byte[] bytesOf(String binaryName) throws IOException;
    }

    /**
     * @param runtime    loader owning the shared Groovy/ASM runtime
     * @param source     primary byte source, usually Launch's class loader
     * @param extraRoots additional jars/directories to search (the mods folder)
     */
    public CompileClassLoader(ClassLoader runtime, ByteSource source, Set<File> extraRoots) {
        super(runtime);
        this.runtime = runtime;
        this.source = source;
        this.extraRoots = new LinkedHashSet<>(extraRoots);
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        Class<?> already = defined.get(name);
        if (already != null) return already;

        if (isDelegated(name)) {
            return runtime.loadClass(name);
        }

        synchronized (getClassLoadingLock(name)) {
            Class<?> again = defined.get(name);
            if (again != null) return again;

            byte[] bytes = null;
            try {
                bytes = source.bytesOf(name);
            } catch (IOException ignored) {
                // fall through to the extra roots
            }
            if (bytes == null) {
                bytes = fromExtraRoots(name);
            }
            if (bytes == null) {
                // Not a game/mod class we can see: let the runtime decide, so a
                // genuinely missing dependency still reports a normal error.
                return runtime.loadClass(name);
            }

            // Bytes read under an obfuscated name describe a class whose internal
            // name differs from the one being requested. Defining them as-is fails
            // with "wrong name"; renaming inside the bytes makes the class
            // self-consistent under the readable name the script uses.
            bytes = ClassByteRenamer.renameTo(bytes, name);

            Class<?> created = defineClass(name, bytes, 0, bytes.length);
            defined.put(name, created);
            if (resolve) resolveClass(created);
            return created;
        }
    }

    /** True when the parent runtime must own this name. */
    private static boolean isDelegated(String name) {
        for (String prefix : DELEGATED_PREFIXES) {
            if (name.startsWith(prefix)) return true;
        }
        return false;
    }

    private byte[] fromExtraRoots(String name) {
        String path = name.replace('.', '/') + ".class";
        for (File root : extraRoots) {
            if (root == null || !root.exists()) continue;
            if (root.isDirectory()) {
                File file = new File(root, path);
                if (!file.isFile()) continue;
                try {
                    return Files.readAllBytes(file.toPath());
                } catch (IOException ignored) {
                    // try the next root
                }
                continue;
            }
            try (ZipFile zip = new ZipFile(root)) {
                ZipEntry entry = zip.getEntry(path);
                if (entry == null) continue;
                try (InputStream in = zip.getInputStream(entry)) {
                    return readFully(in);
                }
            } catch (IOException ignored) {
                // not a readable archive
            }
        }
        return null;
    }

    private static byte[] readFully(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    /** Names this loader has defined, for diagnostics. */
    public List<String> getDefinedNames() {
        return new ArrayList<>(defined.keySet());
    }

    /** Convenience: point the loader at extra jars/directories. */
    public void addRoots(Iterable<File> roots) {
        for (File root : roots) {
            extraRoots.add(root);
        }
    }

    /** Exposed so callers can build a URL form of the roots if needed. */
    public URL[] getRootUrls() {
        List<URL> urls = new ArrayList<>();
        for (File root : extraRoots) {
            try {
                urls.add(root.toURI().toURL());
            } catch (Exception ignored) {
                // a malformed path simply contributes nothing
            }
        }
        return urls.toArray(new URL[0]);
    }
}
