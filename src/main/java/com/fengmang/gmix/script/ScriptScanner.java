package com.fengmang.gmix.script;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Locates the mixin scripts a pack has written and reads them.
 *
 * <p>
 * Only scripts that actually declare a mixin are considered, because anything
 * else belongs to GroovyScript's own {@code postInit}/{@code init} pipeline. A
 * script opts in by naming a mixin anywhere in its text, which is cheap and
 * means users do not need to register files in two places.
 *
 * <p>
 * Two locations are supported, mirroring how GroovyScript organises a pack:
 * <ul>
 * <li>{@code <game>/groovy/mixins/} - dedicated mixin scripts</li>
 * <li>{@code <game>/groovy/preInit/} - scripts that must run before the game
 * settles, which is where early mixins belong</li>
 * </ul>
 */
public final class ScriptScanner {

    /** Directories scanned, relative to the GroovyScript script root. */
    private static final String[] SCAN_DIRECTORIES = {
            "mixins",
            "preInit",
    };

    /** A script file selected for mixin processing. */
    public static final class Script {

        public final File file;
        public final String relativePath;
        private final String text;

        public Script(File file, String relativePath, String text) {
            this.file = file;
            this.relativePath = relativePath;
            this.text = text;
        }

        /** The script's source text. */
        public String getText() {
            return text;
        }
    }

    private static final Pattern MIXIN_ANNOTATION = Pattern.compile(
            "@\\s*(?:org\\.spongepowered\\.asm\\.mixin\\.)?Mixin\\b");

    private ScriptScanner() {}

    /**
     * Finds every script under {@code scriptRoot} that declares a mixin.
     *
     * @param scriptRoot GroovyScript's script root, normally {@code <game>/groovy}
     * @return scripts in a stable order, so build output is reproducible
     */
    public static List<Script> findMixinScripts(File scriptRoot) {
        List<Script> found = new ArrayList<>();
        if (scriptRoot == null || !scriptRoot.isDirectory()) return found;

        for (String directory : SCAN_DIRECTORIES) {
            File root = new File(scriptRoot, directory);
            if (!root.isDirectory()) continue;
            collect(root, scriptRoot, found);
        }

        found.sort((left, right) -> left.relativePath.compareTo(right.relativePath));
        return found;
    }

    private static void collect(File directory, File scriptRoot, List<Script> out) {
        File[] children = directory.listFiles();
        if (children == null) return;

        for (File child : children) {
            if (child.isDirectory()) {
                collect(child, scriptRoot, out);
                continue;
            }
            if (!isGroovySource(child.getName())) continue;

            String text;
            try {
                text = new String(Files.readAllBytes(child.toPath()), StandardCharsets.UTF_8);
            } catch (Exception e) {
                continue;
            }

            if (!MIXIN_ANNOTATION.matcher(text).find()) continue;
            out.add(new Script(child, relativize(scriptRoot, child), text));
        }
    }

    /** True for the file extensions GroovyScript itself treats as scripts. */
    public static boolean isGroovySource(String name) {
        return name.endsWith(".groovy") || name.endsWith(".gvy") || name.endsWith(".gy") || name.endsWith(".gsh");
    }

    private static String relativize(File root, File file) {
        try {
            return root.toPath().toAbsolutePath().normalize()
                    .relativize(file.toPath().toAbsolutePath().normalize())
                    .toString().replace('\\', '/');
        } catch (Exception e) {
            return file.getName();
        }
    }

    /**
     * Extracts the class names a script declares, so the generated mixin config
     * can list them. Handles {@code class}, {@code abstract class} and
     * {@code interface} declarations, including nested Groovy names.
     */
    public static List<String> declaredClassNames(String source) {
        Set<String> names = new LinkedHashSet<>();
        Matcher matcher = Pattern.compile(
                "(?:^|[\\s;{}])(?:abstract\\s+|final\\s+|public\\s+|protected\\s+|private\\s+|static\\s+)*"
                        + "(?:class|interface)\\s+([A-Za-z_$][A-Za-z0-9_$]*)")
                .matcher(source);
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        return new ArrayList<>(names);
    }

    /** All scripts, for callers that want to inspect them. */
    public static List<Script> findAll(File scriptRoot) {
        List<Script> found = new ArrayList<>();
        if (scriptRoot == null || !scriptRoot.isDirectory()) return found;
        collect(scriptRoot, scriptRoot, found);
        found.sort((left, right) -> left.relativePath.compareTo(right.relativePath));
        return Collections.unmodifiableList(found);
    }
}
