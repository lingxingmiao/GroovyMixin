package com.fengmang.gmix.mapper;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.List;
import java.util.Map;

/**
 * Finds the members a compiled mixin refers to, so they can be remapped.
 *
 * <p>
 * Mixin annotations name their target member as a plain string the compiler never
 * checks. Those strings are exactly what must appear in the refmap, and the only
 * reliable place to find them is the annotations themselves:
 *
 * <ul>
 * <li>{@code @Inject}/{@code @Redirect}/{@code @ModifyArg}/{@code @ModifyVariable}
 * etc. carry {@code method} and {@code at}/{@code target} values</li>
 * <li>{@code @Accessor}/{@code @Invoker} name their field or method through
 * {@code value}</li>
 * <li>{@code @At} inside an injection names an invocation target</li>
 * </ul>
 *
 * <p>
 * Only Minecraft and Forge owners are recorded, because mod classes keep their
 * names in production and remapping those would break correct references.
 */
public final class MixinBytecodeScanner {

    private MixinBytecodeScanner() {}

    /**
     * Scans one mixin class and appends its remap entries.
     *
     * @param classBytes compiled, sanitized mixin class
     * @param srg        mapping table
     * @param out        mixin internal name -> (readable member -> obfuscated)
     */
    public static void collectRefmapEntries(byte[] classBytes, SrgMappings srg,
            Map<String, Map<String, String>> out) {
        ClassNode node = new ClassNode();
        new ClassReader(classBytes).accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);

        String owner = mixinTargetOf(node);
        if (owner == null) return;

        for (MethodNode method : node.methods) {
            collectFromAnnotations(owner, method.visibleAnnotations, method.invisibleAnnotations, srg, out, node.name);
        }
        for (FieldNode field : node.fields) {
            collectFromAnnotations(owner, field.visibleAnnotations, field.invisibleAnnotations, srg, out, node.name);
        }
    }

    private static void collectFromAnnotations(String targetOwner, List<AnnotationNode> visible,
            List<AnnotationNode> invisible, SrgMappings srg,
            Map<String, Map<String, String>> out, String mixinName) {
        scan(visible, targetOwner, srg, out, mixinName);
        scan(invisible, targetOwner, srg, out, mixinName);
    }

    private static void scan(List<AnnotationNode> annotations, String targetOwner, SrgMappings srg,
            Map<String, Map<String, String>> out, String mixinName) {
        if (annotations == null) return;
        for (AnnotationNode annotation : annotations) {
            if (annotation.values == null) continue;

            for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
                String key = String.valueOf(annotation.values.get(i));
                Object value = annotation.values.get(i + 1);

                if (value instanceof String) {
                    handleString(key, (String) value, targetOwner, srg, out, mixinName);
                } else if (value instanceof List) {
                    for (Object element : (List<?>) value) {
                        if (element instanceof AnnotationNode) {
                            scan(single((AnnotationNode) element), targetOwner, srg, out, mixinName);
                        }
                    }
                } else if (value instanceof AnnotationNode) {
                    scan(single((AnnotationNode) value), targetOwner, srg, out, mixinName);
                }
            }
        }
    }

    private static List<AnnotationNode> single(AnnotationNode node) {
        List<AnnotationNode> one = new java.util.ArrayList<>(1);
        one.add(node);
        return one;
    }

    /** Interprets one annotation string value. */
    private static void handleString(String key, String value, String targetOwner, SrgMappings srg,
            Map<String, Map<String, String>> out, String mixinName) {
        if (value.isEmpty()) return;

        switch (key) {
            case "method":
                // "name" or "name(desc)" - possibly several separated by ';'
                for (String part : value.split(";")) {
                    String name = memberName(part);
                    if (name != null) addMapping(targetOwner, name, srg, out, mixinName);
                }
                break;
            case "value":
            case "target":
                // @Accessor("field") / @Invoker("method") / @At(target = "owner.name")
                if (value.indexOf('(') >= 0 && value.indexOf('.') < 0) {
                    String name = memberName(value);
                    if (name != null) addMapping(targetOwner, name, srg, out, mixinName);
                } else if (value.indexOf('.') > 0) {
                    int dot = value.lastIndexOf('.');
                    String owner = value.substring(0, dot).replace('.', '/');
                    String name = memberName(value.substring(dot + 1));
                    if (name != null) addMapping(owner, name, srg, out, mixinName);
                } else if (value.indexOf('/') > 0) {
                    int slash = value.lastIndexOf('/');
                    addMapping(value.substring(0, slash), memberName(value.substring(slash + 1)), srg, out, mixinName);
                }
                break;
            default:
                break;
        }
    }

    /** Strips a trailing descriptor: {@code foo(I)V} -> {@code foo}. */
    private static String memberName(String raw) {
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return null;
        int paren = trimmed.indexOf('(');
        if (paren > 0) trimmed = trimmed.substring(0, paren);
        int space = trimmed.indexOf(' ');
        if (space > 0) trimmed = trimmed.substring(space + 1);
        return trimmed.isEmpty() || trimmed.startsWith("<") ? null : trimmed;
    }

    private static void addMapping(String owner, String readable, SrgMappings srg,
            Map<String, Map<String, String>> out, String mixinName) {
        if (owner == null || readable == null) return;
        String obfuscated = srg.obfuscated(owner, readable);
        if (obfuscated != null) {
            RefmapWriter.add(out, mixinName, readable, obfuscated);
        }
    }

    /**
     * Reads the {@code @Mixin} target class.
     *
     * <p>
     * A mixin may target several classes; the first one is used, because the
     * common case is one target per mixin and Mixin applies member names to each
     * target independently anyway.
     */
    private static String mixinTargetOf(ClassNode node) {
        List<AnnotationNode> annotations = node.visibleAnnotations;
        if (annotations == null) annotations = node.invisibleAnnotations;
        if (annotations == null) return null;

        for (AnnotationNode annotation : annotations) {
            if (!"Lorg/spongepowered/asm/mixin/Mixin;".equals(annotation.desc)) continue;
            if (annotation.values == null) continue;

            for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
                String key = String.valueOf(annotation.values.get(i));
                Object value = annotation.values.get(i + 1);
                if ("value".equals(key) && value instanceof List) {
                    for (Object element : (List<?>) value) {
                        if (element instanceof org.objectweb.asm.Type) {
                            org.objectweb.asm.Type type = (org.objectweb.asm.Type) element;
                            if (type.getSort() == org.objectweb.asm.Type.OBJECT) {
                                return type.getInternalName();
                            }
                        }
                    }
                }
            }
        }
        return null;
    }
}
