package com.fengmang.gmix.asm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Turns a Groovy-compiled class into something Mixin will accept as a mixin.
 *
 * <p>
 * Groovy emits a lot of machinery that is fatal for a mixin: the class
 * {@code implements GroovyObject}, carries a {@code metaClass} field plus the
 * {@code get/setMetaClass} pair, and every constructor starts by wiring up the
 * meta class through {@code $getStaticMetaClass()}. Mixin merges methods and
 * fields straight into the target class, so all of that either fails to apply
 * or corrupts the target.
 *
 * <p>
 * This class strips exactly those members, rewrites no-arg constructors down to
 * a plain {@code super()} call, and drops Groovy's {@code @groovy.transform}
 * annotations. Everything the user actually wrote - {@code @Mixin},
 * {@code @Inject}, {@code @Accessor}, {@code @At} and the method bodies - is
 * kept byte-for-byte.
 *
 * <p>
 * The removal list is deliberately narrow: only members whose removal cannot
 * leave a dangling reference in user code are dropped, and constructors are
 * rewritten so no such reference survives.
 */
public final class GroovyClassSanitizer {

    /** Fields Groovy adds for the meta-class protocol and call-site caching. */
    private static final Set<String> GROOVY_FIELDS = new HashSet<>(Arrays.asList(
            "metaClass",
            "__$stMC",
            "$staticClassInfo",
            "$callSiteArray",
            "$getLookupField"));

    /** Methods Groovy adds for the meta-class protocol and call-site caching. */
    private static final Set<String> GROOVY_METHODS = new HashSet<>(Arrays.asList(
            "getMetaClass",
            "setMetaClass",
            "$getStaticMetaClass",
            "$getLookup",
            "$createCallSiteArray",
            "$getCallSiteArray",
            "$createCallSite",
            "invokeMethod",
            "getProperty",
            "setProperty",
            "super$getMetaClass"));

    /** Interfaces Groovy adds; both break mixin merging. */
    private static final Set<String> GROOVY_INTERFACES = new HashSet<>(Arrays.asList(
            "groovy/lang/GroovyObject",
            "groovy/lang/GroovyObjectSupport"));

    private GroovyClassSanitizer() {}

    /** Outcome of sanitizing one class, mainly for logging. */
    public static final class Result {

        public final byte[] bytes;
        public final List<String> removed;

        /**
         * Dynamic call sites that could not be reduced to a plain instruction.
         * A non-empty list means Mixin must not load this class: the surviving
         * {@code invokedynamic} refers to machinery we stripped, so it would fail
         * at runtime with a confusing {@code NoClassDefFoundError} instead of a
         * clear compile-time message.
         */
        public final List<String> unresolvedDynamicCalls;

        Result(byte[] bytes, List<String> removed, List<String> unresolvedDynamicCalls) {
            this.bytes = bytes;
            this.removed = removed;
            this.unresolvedDynamicCalls = unresolvedDynamicCalls;
        }
    }

    /**
     * Sanitizes one Groovy-compiled class.
     *
     * @param input class bytes as produced by the Groovy compiler
     * @return cleaned bytes plus a human-readable list of what was removed
     */
    public static Result sanitize(byte[] input) {
        ClassReader reader = new ClassReader(input);
        ClassNode node = new ClassNode();

        // Skip debug info. The local variable table Groovy emits names every local
        // in readable form, and Mixin rewrites that table through its remapper
        // during apply. A local typed as a Minecraft class then makes Mixin look
        // up metadata for a name that does not exist under obfuscation, and the
        // whole mixin fails to apply with ClassMetadataNotFoundException. Frames
        // are unaffected: Mixin recomputes them, and locals are not needed to
        // merge a method body.
        reader.accept(node, ClassReader.SKIP_DEBUG);

        List<String> removed = new ArrayList<>();
        List<String> unresolved = new ArrayList<>();

        for (Iterator<String> it = node.interfaces.iterator(); it.hasNext();) {
            String iface = it.next();
            if (GROOVY_INTERFACES.contains(iface)) {
                it.remove();
                removed.add("interface " + iface);
            }
        }

        for (Iterator<FieldNode> it = node.fields.iterator(); it.hasNext();) {
            FieldNode field = it.next();
            if (GROOVY_FIELDS.contains(field.name)) {
                it.remove();
                removed.add("field " + field.name);
            }
        }

        for (Iterator<MethodNode> it = node.methods.iterator(); it.hasNext();) {
            MethodNode method = it.next();
            if (GROOVY_METHODS.contains(method.name)) {
                it.remove();
                removed.add("method " + method.name + method.desc);
            }
        }

        dropDanglingStaticInitializers(node, removed);

        for (MethodNode method : node.methods) {
            if ("<init>".equals(method.name) && "()V".equals(method.desc)) {
                rewriteConstructor(node, method);
                removed.add("rewrote " + method.name + method.desc + " to plain super()");
            }
            rewriteCastCallSites(node, method, removed, unresolved);
        }

        node.visibleAnnotations = dropGroovyAnnotations(node.visibleAnnotations);
        node.invisibleAnnotations = dropGroovyAnnotations(node.invisibleAnnotations);

        // COMPUTE_MAXS only: the constructors we rewrote are hand-built, and
        // frames are recomputed by Mixin later anyway.
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return new Result(writer.toByteArray(), removed, unresolved);
    }

    /**
     * Replaces Groovy's {@code cast} call sites with a plain {@code CHECKCAST}.
     *
     * <p>
     * Even with static compilation, Groovy lowers an explicit cast such as
     * {@code (Object) this} into a dynamic call through {@code IndyInterface}.
     * That call is backed by machinery this sanitizer removes, so leaving it in
     * place produces a mixin that throws the first time the injected method runs.
     * A cast is statically knowable, so it can be emitted directly.
     *
     * <p>
     * Any other surviving dynamic call is recorded as unresolved rather than
     * silently shipped, because it would fail later in a much less obvious way.
     */
    private static void rewriteCastCallSites(ClassNode node, MethodNode method,
            List<String> removed, List<String> unresolved) {
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (!(insn instanceof InvokeDynamicInsnNode)) continue;

            InvokeDynamicInsnNode call = (InvokeDynamicInsnNode) insn;
            if (!isGroovyIndyBootstrap(call.bsm)) continue;

            if ("cast".equals(call.name)) {
                org.objectweb.asm.Type target = org.objectweb.asm.Type.getReturnType(call.desc);
                if (target.getSort() == org.objectweb.asm.Type.OBJECT || target.getSort() == org.objectweb.asm.Type.ARRAY) {
                    method.instructions.set(call, new TypeInsnNode(Opcodes.CHECKCAST, target.getInternalName()));
                    removed.add("dynamic cast site in " + method.name + " -> CHECKCAST " + target.getInternalName());
                    continue;
                }
            }

            unresolved.add(method.name + method.desc + " -> " + call.name + call.desc);
        }
    }

    /** True when the bootstrap belongs to Groovy's invokedynamic runtime. */
    private static boolean isGroovyIndyBootstrap(Handle handle) {
        return handle != null && handle.getOwner() != null && handle.getOwner().startsWith("org/codehaus/groovy/");
    }

    /**
     * Removes a static initializer whose whole body referenced the meta-class
     * machinery we just deleted. Such a {@code <clinit>} would otherwise throw
     * {@code NoSuchMethodError} the moment the target class loads.
     */
    private static void dropDanglingStaticInitializers(ClassNode node, List<String> removed) {
        for (Iterator<MethodNode> it = node.methods.iterator(); it.hasNext();) {
            MethodNode method = it.next();
            if (!"<clinit>".equals(method.name)) continue;

            boolean touchesGroovy = false;
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (insn instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) insn;
                    if (GROOVY_METHODS.contains(call.name)) {
                        touchesGroovy = true;
                        break;
                    }
                } else if (insn instanceof FieldInsnNode) {
                    FieldInsnNode access = (FieldInsnNode) insn;
                    if (GROOVY_FIELDS.contains(access.name)) {
                        touchesGroovy = true;
                        break;
                    }
                }
            }

            if (touchesGroovy) {
                it.remove();
                removed.add("method <clinit> (referenced removed meta-class members)");
            }
        }
    }

    /** Replaces a constructor body with {@code super();} only. */
    private static void rewriteConstructor(ClassNode node, MethodNode method) {
        method.instructions.clear();
        method.tryCatchBlocks = new ArrayList<>();
        method.localVariables = null;
        method.visibleLocalVariableAnnotations = null;
        method.invisibleLocalVariableAnnotations = null;

        InsnList code = method.instructions;
        code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        code.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, node.superName, "<init>", "()V", false));
        code.add(new InsnNode(Opcodes.RETURN));
    }

    /** Drops {@code @groovy.transform.*} annotations, which mean nothing to Mixin. */
    private static List<AnnotationNode> dropGroovyAnnotations(List<AnnotationNode> annotations) {
        if (annotations == null) return null;
        List<AnnotationNode> kept = new ArrayList<>(annotations.size());
        for (AnnotationNode annotation : annotations) {
            if (annotation.desc.startsWith("Lgroovy/transform/")) continue;
            kept.add(annotation);
        }
        return kept.isEmpty() ? null : kept;
    }
}
