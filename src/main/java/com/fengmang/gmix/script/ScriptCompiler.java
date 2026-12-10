package com.fengmang.gmix.script;

import com.fengmang.gmix.asm.GroovyClassSanitizer;
import com.fengmang.gmix.core.GroovyMixinLog;
import groovy.lang.GroovyClassLoader;
import org.codehaus.groovy.ast.AnnotationNode;
import org.codehaus.groovy.ast.ClassHelper;
import org.codehaus.groovy.ast.ClassNode;
import org.codehaus.groovy.classgen.GeneratorContext;
import org.codehaus.groovy.control.CompilationFailedException;
import org.codehaus.groovy.control.CompilationUnit;
import org.codehaus.groovy.control.CompilePhase;
import org.codehaus.groovy.control.CompilerConfiguration;
import org.codehaus.groovy.control.Phases;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.control.customizers.CompilationCustomizer;
import groovyjarjarasm.asm.ClassVisitor;
import groovyjarjarasm.asm.ClassWriter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Compiles a mixin script into Mixin-ready class bytes.
 *
 * <p>
 * Three things happen here, each solving a problem that would otherwise make the
 * whole feature silently broken:
 *
 * <ol>
 * <li><b>Every class is forced static.</b> Groovy's default dynamic dispatch
 * emits {@code invokedynamic} call sites and {@code $callSiteArray} machinery.
 * Those reference the meta-class protocol, which
 * {@link GroovyClassSanitizer} removes - so the mixin would die with
 * {@code NoClassDefFoundError} the first time the injected method ran. Adding
 * {@code @CompileStatic} turns all of that into plain, self-contained calls, so
 * users get to write normal Groovy without knowing about it.</li>
 *
 * <li><b>Classes get a dedicated package.</b> A mixin config names one package
 * for all of its mixins, and scripts legitimately declare classes in the default
 * package. The script package is prepended so each script maps to exactly one
 * config.</li>
 *
 * <li><b>The result is sanitized</b> down to a plain Java class, so Mixin can
 * merge it into the target.</li>
 * </ol>
 */
public final class ScriptCompiler {

    /** A compiled, sanitized mixin class. */
    public static final class CompiledClass {

        public final String binaryName;
        public final String simpleName;
        public final byte[] bytes;

        /**
         * Whether this class carries {@code @Mixin}.
         *
         * <p>
         * Only these may appear in a mixin config. A script may legitimately
         * compile helper classes too, and listing one there makes Mixin fail with
         * "not a mixin" instead of applying the real ones.
         */
        public final boolean isMixin;

        CompiledClass(String binaryName, byte[] bytes, boolean isMixin) {
            this.binaryName = binaryName;
            this.simpleName = binaryName.substring(binaryName.lastIndexOf('.') + 1);
            this.bytes = bytes;
            this.isMixin = isMixin;
        }
    }

    /** Everything one script produced. */
    public static final class CompilationResult {

        public final ScriptScanner.Script script;
        public final String packageName;
        public final List<CompiledClass> classes;

        CompilationResult(ScriptScanner.Script script, String packageName, List<CompiledClass> classes) {
            this.script = script;
            this.packageName = packageName;
            this.classes = classes;
        }
    }

    private ScriptCompiler() {}

    /**
     * Compiles one script.
     *
     * @param script       the script to compile
     * @param scriptId     stable identifier used to build the package name
     * @param resolvers    loader providing type information without loading the game
     * @return compiled mixin classes, or {@code null} when the script failed
     */
    public static CompilationResult compile(ScriptScanner.Script script, String scriptId, CompileClassLoader resolvers) {
        String packageName = sanitizePackage(scriptId);
        String source = withPackage(script.getText(), packageName);

        CompilerConfiguration config = new CompilerConfiguration();
        config.setSourceEncoding("UTF-8");
        config.setTargetBytecode("1.8");
        config.addCompilationCustomizers(new ForceStaticCompilation());

        // The Groovy loader only resolves types; it never defines game classes,
        // because every such request is answered by the compiling loader.
        GroovyClassLoader groovyLoader = new GroovyClassLoader(resolvers, config, false);

        CompilationUnit unit = new CompilationUnit(config, null, groovyLoader);
        unit.addSource(script.file.getName(), source);

        final List<byte[]> raw = new ArrayList<>();
        final List<String> names = new ArrayList<>();

        unit.setClassgenCallback(new CompilationUnit.ClassgenCallback() {

            @Override
            public void call(ClassVisitor writer, ClassNode classNode) throws CompilationFailedException {
                raw.add(((ClassWriter) writer).toByteArray());
                names.add(classNode.getName());
            }
        });

        try {
            unit.compile(Phases.CLASS_GENERATION);
        } catch (CompilationFailedException e) {
            GroovyMixinLog.error("Failed to compile mixin script {}: {}", script.relativePath, e.getMessage());
            return null;
        } catch (Throwable t) {
            GroovyMixinLog.error("Unexpected failure compiling {}: {}", script.relativePath, t.toString());
            return null;
        }

        List<CompiledClass> compiled = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            String name = names.get(i);
            GroovyClassSanitizer.Result sanitized = GroovyClassSanitizer.sanitize(raw.get(i));
            if (!sanitized.removed.isEmpty()) {
                GroovyMixinLog.debug("Sanitized {}: removed {}", name, sanitized.removed);
            }
            if (!sanitized.unresolvedDynamicCalls.isEmpty()) {
                // Shipping these would produce a mixin that loads fine and then
                // explodes when its injected method finally runs. Failing here
                // points straight at the construct that caused it.
                GroovyMixinLog.error(
                        "Mixin class {} still contains dynamic calls that cannot survive being transplanted into the target class: {}",
                        name, sanitized.unresolvedDynamicCalls);
                GroovyMixinLog.error(
                        "Rewrite these using explicit types - for example declare the local as a typed variable instead of relying on Groovy's dynamic dispatch.");
                return null;
            }
            compiled.add(new CompiledClass(name, sanitized.bytes, hasMixinAnnotation(sanitized.bytes)));
        }

        Map<String, CompiledClass> byName = new LinkedHashMap<>();
        for (CompiledClass clazz : compiled) byName.put(clazz.binaryName, clazz);
        return new CompilationResult(script, packageName, new ArrayList<>(byName.values()));
    }

    /**
     * Prepends a package declaration when the script does not declare one.
     * A script that already has a package keeps it, and that package becomes the
     * script's config package instead.
     */
    private static String withPackage(String source, String packageName) {
        String existing = declaredPackage(source);
        if (existing != null) return source;

        // A package statement must precede every other statement, but comments
        // and blank lines are free to sit above it.
        return "package " + packageName + "\n" + source;
    }

    /**
     * Reports whether a compiled class is annotated with {@code @Mixin}.
     *
     * <p>
     * {@code @Mixin} has CLASS retention, so it appears in the invisible
     * annotations rather than the runtime-visible ones.
     */
    private static boolean hasMixinAnnotation(byte[] classBytes) {
        org.objectweb.asm.tree.ClassNode node = new org.objectweb.asm.tree.ClassNode();
        new org.objectweb.asm.ClassReader(classBytes).accept(node, org.objectweb.asm.ClassReader.SKIP_CODE);

        return declaresMixin(node.visibleAnnotations) || declaresMixin(node.invisibleAnnotations);
    }

    private static boolean declaresMixin(java.util.List<org.objectweb.asm.tree.AnnotationNode> annotations) {
        if (annotations == null) return false;
        for (org.objectweb.asm.tree.AnnotationNode annotation : annotations) {
            if ("Lorg/spongepowered/asm/mixin/Mixin;".equals(annotation.desc)) return true;
        }
        return false;
    }

    /** Reads the script's own package declaration, if any. */
    public static String declaredPackage(String source) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("(?m)^\\s*package\\s+([A-Za-z_$][A-Za-z0-9_$.]*)")
                .matcher(source);
        return matcher.find() ? matcher.group(1) : null;
    }

    /** Builds a valid Java package segment from a script path. */
    private static String sanitizePackage(String scriptId) {
        StringBuilder builder = new StringBuilder("gmix.scripts.");
        for (int i = 0; i < scriptId.length(); i++) {
            char c = scriptId.charAt(i);
            builder.append(Character.isLetterOrDigit(c) ? Character.toLowerCase(c) : '.');
        }
        String result = builder.toString().replaceAll("\\.+", ".");
        if (result.endsWith(".")) result = result.substring(0, result.length() - 1);
        return result;
    }

    /**
     * Adds {@code @CompileStatic} to every declared class.
     *
     * <p>
     * Doing this here rather than asking users to write it keeps scripts short
     * and makes the dynamic-dispatch trap impossible to fall into by accident.
     */
    private static final class ForceStaticCompilation extends CompilationCustomizer {

        private static final ClassNode COMPILE_STATIC = ClassHelper.make("groovy.transform.CompileStatic");
        private static final String COMPILE_STATIC_NAME = "groovy.transform.CompileStatic";

        ForceStaticCompilation() {
            super(CompilePhase.CONVERSION);
        }

        @Override
        public void call(SourceUnit source, GeneratorContext context, ClassNode classNode)
                throws CompilationFailedException {
            // Skip synthetic script holders, which are already static.
            if (classNode.isScript()) return;
            for (AnnotationNode annotation : classNode.getAnnotations()) {
                if (COMPILE_STATIC_NAME.equals(annotation.getClassNode().getName())) return;
            }
            classNode.addAnnotation(new AnnotationNode(COMPILE_STATIC));
        }
    }
}
