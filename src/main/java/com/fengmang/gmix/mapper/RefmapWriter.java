package com.fengmang.gmix.mapper;

import com.fengmang.gmix.core.GroovyMixinLog;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Produces the refmap Mixin needs to find members in a production client.
 *
 * <p>
 * A script writes {@code @Inject(method = "shouldConsume", ...)}. At runtime the
 * real method is {@code func_...}, so the mixin would silently fail. Mixin's
 * answer is a refmap: the config declares a JSON file that maps every readable
 * name used inside the mixin to its obfuscated equivalent. Mixin consults it
 * while applying the mixin and substitutes the real name.
 *
 * <p>
 * The refmap is built by walking the annotation values that reference members -
 * {@code @Inject}/{@code @Redirect}/{@code @ModifyVariable} style {@code =}
 * targets, and {@code @Accessor}/{@code @Invoker} fields - and looking each one
 * up in the SRG table. Anything unknown is left alone, which is the correct
 * behaviour for mod classes that are never obfuscated.
 *
 * <p>
 * Nothing is emitted in a development environment, where names are already
 * readable and a refmap would rename correct names into nonsense.
 */
public final class RefmapWriter {

    private RefmapWriter() {}

    /**
     * Builds refmap JSON for a mixin config.
     *
     * @param mixinConfigName the config's own name, used as the refmap context
     * @param entries         mixin class internal name -> (readable member -> obfuscated)
     * @return JSON text, or {@code null} when nothing needed remapping
     */
    public static String buildJson(String mixinConfigName, Map<String, Map<String, String>> entries) {
        if (entries.isEmpty()) return null;

        StringBuilder json = new StringBuilder();
        json.append("{\n  \"mappings\": {\n");
        appendGroups(json, entries);
        json.append("  },\n");
        json.append("  \"data\": {\n    \"searge\": {\n");
        appendGroups(json, entries);
        json.append("    }\n  }\n}\n");

        GroovyMixinLog.debug("Refmap for {} covers {} mixin classes (context {}).",
                mixinConfigName, entries.size(), mixinConfigName);
        return json.toString();
    }

    private static void appendGroups(StringBuilder json, Map<String, Map<String, String>> entries) {
        int classIndex = 0;
        for (Map.Entry<String, Map<String, String>> mixin : entries.entrySet()) {
            json.append("    \"").append(escape(mixin.getKey())).append("\": {\n");

            int memberIndex = 0;
            for (Map.Entry<String, String> member : mixin.getValue().entrySet()) {
                json.append("      \"").append(escape(member.getKey())).append("\": \"")
                        .append(escape(member.getValue())).append("\"");
                json.append(++memberIndex < mixin.getValue().size() ? ",\n" : "\n");
            }

            json.append("    }");
            json.append(++classIndex < entries.size() ? ",\n" : "\n");
        }
    }

    /** Records one mapping, ignoring names that need no change. */
    public static void add(Map<String, Map<String, String>> entries, String mixinClass, String readable, String obfuscated) {
        if (readable == null || obfuscated == null || readable.equals(obfuscated)) return;
        entries.computeIfAbsent(mixinClass, key -> new LinkedHashMap<>()).put(readable, obfuscated);
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
