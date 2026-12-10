package com.fengmang.gmix.core;

import com.fengmang.gmix.script.CompileClassLoader;
import com.fengmang.gmix.script.ScriptCompiler;
import com.fengmang.gmix.script.ScriptScanner;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.launchwrapper.LaunchClassLoader;
import org.spongepowered.asm.mixin.Mixins;

import java.io.File;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Brings script-defined mixin classes into Mixin's world.
 *
 * <p>
 * <b>The registration problem.</b> Mixin normally discovers mixins by name from
 * a config file on the classpath, then loads each one through
 * {@code Launch.classLoader}. Script classes do not exist on the classpath -
 * they are produced at runtime - so Mixin can never find them on its own.
 *
 * <p>
 * <b>The solution.</b> The compiled bytes are written into a directory that is
 * added to {@code Launch.classLoader} as a URL. Mixin then loads the mixin class
 * the same way it loads any other, finds the {@code @Mixin} annotation, and
 * applies it normally. This keeps us inside Mixin's supported model - no
 * reflective poking at Mixin's internals, no fake class definitions.
 *
 * <p>
 * A sibling {@code .refmap.json} is written next to each config so member names
 * resolve in a production client.
 */
public final class MixinRegistrar {

    /** Directory, relative to the game dir, that holds generated mixin artifacts. */
    public static final String OUTPUT_DIRECTORY = "config/groovymixin/classes";

    /** Prefix of every config this mod generates. */
    public static final String CONFIG_PREFIX = "gmix.script.";

    /** Config holding the sandbox-unlock mixins, which ship inside this jar. */
    public static final String UNLOCK_CONFIG = "gmix.unlock.json";

    /** Package of the sandbox-unlock mixins. */
    private static final String UNLOCK_PACKAGE = "com.fengmang.gmix.unlock.mixin";

    /** Config plugin that decides whether the unlock mixins apply. */
    private static final String UNLOCK_PLUGIN = "com.fengmang.gmix.unlock.SandboxUnlockMixinPlugin";

    /** Simple names of the sandbox-unlock mixins. */
    private static final String[] UNLOCK_MIXINS = {
            "GroovySecurityManagerMixin",
            "GroovyFilePathMixin",
    };

    private final File gameDirectory;
    private final File outputRoot;
    private final List<String> registeredConfigNames = new ArrayList<>();

    public MixinRegistrar(File gameDirectory) {
        this.gameDirectory = gameDirectory;
        this.outputRoot = new File(gameDirectory, OUTPUT_DIRECTORY);
    }

    /** Config names produced by {@link #registerAll()}, in registration order. */
    public List<String> getRegisteredConfigNames() {
        return new ArrayList<>(registeredConfigNames);
    }

    /**
     * Compiles every mixin script and registers the result with Mixin.
     *
     * @return number of mixin configs registered
     */
    public int registerAll() {
        File scriptRoot = new File(gameDirectory, "groovy");
        List<ScriptScanner.Script> scripts = ScriptScanner.findMixinScripts(scriptRoot);

        if (scripts.isEmpty()) {
            GroovyMixinLog.info("No mixin scripts found under {}.", scriptRoot.getPath());
            return 0;
        }

        GroovyMixinLog.info("Found {} mixin script(s).", scripts.size());

        prepareOutputDirectory();

        CompileClassLoader resolvers = createResolvers();
        List<String> registeredConfigs = new ArrayList<>();

        for (ScriptScanner.Script script : scripts) {
            String scriptId = scriptIdOf(script);
            ScriptCompiler.CompilationResult result;
            try {
                result = ScriptCompiler.compile(script, scriptId, resolvers);
            } catch (Throwable t) {
                GroovyMixinLog.error("Mixin script {} threw while compiling; skipping it.", script.relativePath, t);
                continue;
            }

            if (result == null || result.classes.isEmpty()) {
                GroovyMixinLog.warn("Mixin script {} produced no classes; skipping it.", script.relativePath);
                continue;
            }

            String configName = CONFIG_PREFIX + scriptId + ".json";
            try {
                if (!writeArtifacts(result, configName)) {
                    GroovyMixinLog.warn("Mixin script {} declares no @Mixin class; skipping it.", script.relativePath);
                    continue;
                }
            } catch (Exception e) {
                GroovyMixinLog.error("Failed writing mixin artifacts for {}; skipping it.", script.relativePath, e);
                continue;
            }

            registeredConfigs.add(configName);
            GroovyMixinLog.info("Prepared {} mixin class(es) from {} as {}.", result.classes.size(), script.relativePath, configName);
        }

        if (registeredConfigs.isEmpty() && !SandboxUnlock.isRequested()) {
            GroovyMixinLog.warn("No mixin script could be prepared; nothing will be applied.");
            return 0;
        }

        // The unlock mixins ship with this mod rather than being generated, but
        // still need a config so Mixin will load them. It is always registered
        // once an unlock is requested; the plugin decides at load time whether the
        // mixins inside actually apply.
        if (SandboxUnlock.isRequested()) {
            try {
                writeUnlockConfig();
                registeredConfigs.add(UNLOCK_CONFIG);
            } catch (Exception e) {
                GroovyMixinLog.error("Could not write the sandbox unlock mixin config.", e);
            }
        }

        if (registeredConfigs.isEmpty()) {
            GroovyMixinLog.warn("Nothing to register.");
            return 0;
        }

        addOutputToClassLoader();
        for (String configName : registeredConfigs) {
            Mixins.addConfiguration(configName);
            registeredConfigNames.add(configName);
            GroovyMixinLog.debug("Registered mixin config {}.", configName);
        }

        GroovyMixinLog.info("Registered {} mixin config(s) from scripts.", registeredConfigs.size());
        return registeredConfigs.size();
    }

    /** Writes the config that names the sandbox-unlock mixins. */
    private void writeUnlockConfig() throws Exception {
        StringBuilder json = new StringBuilder();
        json.append("{\n");
        json.append("  \"package\": \"").append(UNLOCK_PACKAGE).append("\",\n");
        json.append("  \"required\": false,\n");
        json.append("  \"minVersion\": \"0.8\",\n");
        json.append("  \"compatibilityLevel\": \"JAVA_8\",\n");
        json.append("  \"plugin\": \"").append(UNLOCK_PLUGIN).append("\",\n");
        json.append("  \"mixins\": [");
        for (int i = 0; i < UNLOCK_MIXINS.length; i++) {
            json.append("\n    \"").append(UNLOCK_MIXINS[i]).append("\"");
            if (i + 1 < UNLOCK_MIXINS.length) json.append(',');
        }
        json.append("\n  ]\n}\n");

        java.nio.file.Files.write(new File(outputRoot, UNLOCK_CONFIG).toPath(),
                json.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        GroovyMixinLog.debug("Wrote sandbox unlock mixin config {}.", UNLOCK_CONFIG);
    }

    /**
     * Registers a placeholder config so the post-queue hook is still reached.
     *
     * <p>
     * A mixin config may never be empty and MixinBooter skips a loader that
     * reports no configs, so a pack that only wants the unlock still needs one
     * harmless config registered to reach the hook that performs it.
     */
    public void registerPlaceholder(String configName) {
        try {
            String json = "{\n"
                    + "  \"package\": \"com.fengmang.gmix.placeholder\",\n"
                    + "  \"required\": false,\n"
                    + "  \"minVersion\": \"0.8\",\n"
                    + "  \"compatibilityLevel\": \"JAVA_8\",\n"
                    + "  \"mixins\": [\"Placeholder\"]\n"
                    + "}\n";
            File target = new File(outputRoot, configName);
            File parent = target.getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();
            java.nio.file.Files.write(target.toPath(), json.getBytes(java.nio.charset.StandardCharsets.UTF_8));

            addOutputToClassLoader();
            Mixins.addConfiguration(configName);
            registeredConfigNames.add(configName);
            GroovyMixinLog.debug("Registered placeholder config {}.", configName);
        } catch (Exception e) {
            GroovyMixinLog.error("Could not register the placeholder config.", e);
        }
    }

    /**
     * Writes the class files, the mixin config and its refmap.
     *
     * @return {@code false} when the script declared no mixin, so no config was
     *         written and the script should not be registered
     */
    private boolean writeArtifacts(ScriptCompiler.CompilationResult result, String configName) throws Exception {
        File classDirectory = new File(outputRoot, result.packageName.replace('.', '/'));
        if (!classDirectory.isDirectory() && !classDirectory.mkdirs()) {
            throw new IllegalStateException("Cannot create " + classDirectory);
        }

        List<String> simpleNames = new ArrayList<>();
        for (ScriptCompiler.CompiledClass compiled : result.classes) {
            File target = new File(outputRoot, compiled.binaryName.replace('.', '/') + ".class");
            File parent = target.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                throw new IllegalStateException("Cannot create " + parent);
            }
            java.nio.file.Files.write(target.toPath(), compiled.bytes);

            // Only annotated mixins belong in the config; a helper class listed
            // there would make Mixin reject the whole config.
            if (compiled.isMixin) {
                simpleNames.add(compiled.simpleName);
            } else {
                GroovyMixinLog.debug("{} is not annotated with @Mixin; compiled as a helper class.", compiled.binaryName);
            }
            GroovyMixinLog.debug("Wrote mixin class {} ({} bytes).", compiled.binaryName, compiled.bytes.length);
        }

        if (simpleNames.isEmpty()) return false;

        String refmapName = configName.replace(".json", ".refmap.json");
        String refmapJson = buildRefmap(result, refmapName);
        if (refmapJson != null) {
            java.nio.file.Files.write(new File(outputRoot, refmapName).toPath(),
                    refmapJson.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        java.nio.file.Files.write(new File(outputRoot, configName).toPath(),
                buildConfig(result, simpleNames, refmapJson != null ? refmapName : null)
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return true;
    }

    /**
     * Builds the refmap by finding the members each mixin refers to.
     *
     * <p>
     * Only Minecraft and Forge members are remapped; mod classes keep their names
     * in production, so remapping them would break working references.
     */
    private String buildRefmap(ScriptCompiler.CompilationResult result, String refmapName) {
        if (com.fengmang.gmix.mapper.SrgMappings.isDeobfuscatedEnvironment()) {
            return null;
        }

        com.fengmang.gmix.mapper.SrgMappings srg = com.fengmang.gmix.mapper.SrgMappings.get();
        if (!srg.isAvailable()) return null;

        java.util.Map<String, java.util.Map<String, String>> entries = new java.util.LinkedHashMap<>();

        try {
            java.io.File classDirectory = new File(outputRoot, result.packageName.replace('.', '/'));
            for (File file : listClassFiles(classDirectory)) {
                byte[] bytes = java.nio.file.Files.readAllBytes(file.toPath());
                com.fengmang.gmix.mapper.MixinBytecodeScanner.collectRefmapEntries(bytes, srg, entries);
            }
        } catch (Exception e) {
            GroovyMixinLog.error("Failed scanning compiled mixins for remapping.", e);
            return null;
        }

        return com.fengmang.gmix.mapper.RefmapWriter.buildJson(refmapName, entries);
    }

    private static List<File> listClassFiles(File directory) {
        List<File> files = new ArrayList<>();
        File[] children = directory.listFiles();
        if (children == null) return files;
        for (File child : children) {
            if (child.isDirectory()) {
                files.addAll(listClassFiles(child));
            } else if (child.getName().endsWith(".class")) {
                files.add(child);
            }
        }
        return files;
    }

    /** Serializes the mixin config JSON Mixin expects. */
    private static String buildConfig(ScriptCompiler.CompilationResult result, List<String> simpleNames, String refmapName) {
        StringBuilder json = new StringBuilder();
        json.append("{\n");
        json.append("  \"package\": \"").append(result.packageName).append("\",\n");
        json.append("  \"required\": true,\n");
        if (refmapName != null) {
            json.append("  \"refmap\": \"").append(refmapName).append("\",\n");
        }
        json.append("  \"minVersion\": \"0.8\",\n");
        json.append("  \"compatibilityLevel\": \"JAVA_8\",\n");

        json.append("  \"mixins\": [");
        for (int i = 0; i < simpleNames.size(); i++) {
            json.append("\n    \"").append(simpleNames.get(i)).append("\"");
            if (i + 1 < simpleNames.size()) json.append(',');
        }
        json.append("\n  ]\n");
        json.append("}\n");
        return json.toString();
    }

    /** Makes the output directory visible to Mixin's class lookups. */
    private void addOutputToClassLoader() {
        try {
            LaunchClassLoader classLoader = Launch.classLoader;
            URL url = outputRoot.toURI().toURL();
            // addURL is idempotent enough for our purposes; duplicates are harmless
            // but re-adding on every launch keeps stale dirs from piling up.
            if (!classLoader.getSources().contains(url)) {
                classLoader.addURL(url);
            }
            GroovyMixinLog.debug("Added {} to the Launch class loader.", outputRoot.getPath());
        } catch (Throwable t) {
            GroovyMixinLog.error("Could not add the mixin output directory to the class loader.", t);
        }
    }

    private void prepareOutputDirectory() {
        if (outputRoot.isDirectory()) {
            deleteRecursively(outputRoot);
        }
        if (!outputRoot.mkdirs() && !outputRoot.isDirectory()) {
            GroovyMixinLog.warn("Could not create {}; stale mixin classes may be used.", outputRoot.getPath());
        }
    }

    private static void deleteRecursively(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) deleteRecursively(child);
        }
        if (!file.delete()) {
            GroovyMixinLog.debug("Could not delete {}", file.getPath());
        }
    }

    /** Stable identifier for a script, used in config and package names. */
    private static String scriptIdOf(ScriptScanner.Script script) {
        String path = script.relativePath;
        int dot = path.lastIndexOf('.');
        if (dot > 0) path = path.substring(0, dot);
        return path.replace('/', '.').replace('\\', '.');
    }

    /**
     * Builds the compiler's type resolver.
     *
     * <p>
     * The primary source is the launch loader, so anything the game or a mod can
     * see is visible to the script. The mods folder is a fallback for jars the
     * loader has not opened yet.
     *
     * <p>
     * Minecraft classes are routed through {@link NameRemapper}, because on a
     * production client they are stored under obfuscated names and the readable
     * name a script uses simply does not exist on disk. Without that step, a class
     * whose signature mentions {@code net.minecraft.world.World} cannot be parsed
     * at all.
     */
    private CompileClassLoader createResolvers() {
        Set<File> roots = new LinkedHashSet<>();
        File mods = new File(gameDirectory, "mods");
        if (mods.isDirectory()) {
            File[] jars = mods.listFiles();
            if (jars != null) {
                for (File jar : jars) {
                    if (jar.isFile() && jar.getName().endsWith(".jar")) roots.add(jar);
                }
            }
        }

        CompileClassLoader.ByteSource source = binaryName -> {
            try {
                return NameRemapper.readBytes(binaryName.replace('.', '/'));
            } catch (Exception e) {
                return null;
            }
        };

        return new CompileClassLoader(MixinRegistrar.class.getClassLoader(), source, roots);
    }
}
