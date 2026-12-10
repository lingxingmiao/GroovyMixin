import java.io.File;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.List;

/**
 * Shows which classes the compiler's resolver can and cannot see.
 *
 * <p>
 * The reported failure was "Unable to configure ChunkLoaderManager due to missing
 * dependency net/minecraft/world/World", which Groovy raises when it cannot load a
 * type referenced by a class it is parsing. That points at the resolver, not at
 * the script or the sandbox.
 *
 * <p>
 * This asks the same source the mod has to use - bytes from the launch loader -
 * for a handful of classes along the dependency chain, so the first missing link
 * is obvious instead of inferred.
 */
public final class ResolveProbe {

    public static void main(String[] args) throws Exception {
        String modsDir = args[0];

        // Mirror what MixinRegistrar does: get bytes from the launch loader.
        Class<?> launch = Class.forName("net.minecraft.launchwrapper.Launch");
        Object classLoader = launch.getField("classLoader").get(null);
        Method getClassBytes = classLoader.getClass().getMethod("getClassBytes", String.class);

        List<String> chain = new ArrayList<>();
        chain.add("codechicken.chunkloader.manager.ChunkLoaderManager");
        chain.add("codechicken.chunkloader.manager.OrganiserStorage");
        chain.add("net.minecraft.world.World");
        chain.add("net.minecraft.world.WorldServer");
        chain.add("net.minecraft.entity.player.EntityPlayer");
        chain.add("net.minecraft.nbt.NBTTagCompound");

        System.out.println("-- bytes from launch loader --");
        for (String name : chain) {
            String result;
            try {
                byte[] bytes = (byte[]) getClassBytes.invoke(classLoader, name);
                result = bytes == null ? "null" : (bytes.length + " bytes");
            } catch (Throwable t) {
                Throwable cause = t.getCause() == null ? t : t.getCause();
                result = "ERROR " + cause.getClass().getSimpleName();
            }
            System.out.printf("  %-55s %s%n", name, result);
        }

        System.out.println("-- bytes from the mods jars on disk --");
        File mods = new File(modsDir);
        File[] jars = mods.listFiles((dir, n) -> n.endsWith(".jar"));
        if (jars == null) {
            System.out.println("  no mods directory");
            return;
        }
        for (String name : chain) {
            String path = name.replace('.', '/') + ".class";
            System.out.printf("  %-55s %s%n", name, findInJars(jars, path));
        }

        System.out.println("-- what is on the launch loader sources --");
        Method getSources = classLoader.getClass().getMethod("getSources");
        @SuppressWarnings("unchecked")
        List<URL> sources = (List<URL>) getSources.invoke(classLoader);
        System.out.println("  source count: " + sources.size());
        for (URL url : sources) {
            String s = url.toString();
            if (s.contains("minecraft") || s.contains("cleanroom") || s.contains("ChickenChunks")) {
                System.out.println("  " + s);
            }
        }
    }

    private static String findInJars(File[] jars, String path) {
        for (File jar : jars) {
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(jar)) {
                java.util.zip.ZipEntry entry = zip.getEntry(path);
                if (entry != null) return "FOUND in " + jar.getName();
            } catch (Exception ignored) {
                // not a readable archive
            }
        }
        return "NOT in any mods jar";
    }

    static {
        // Keeps the URLClassLoader import meaningful for readers scanning imports.
        URLClassLoader.class.getName();
    }
}
