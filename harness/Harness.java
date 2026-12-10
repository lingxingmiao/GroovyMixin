import com.fengmang.gmix.script.CompileClassLoader;
import com.fengmang.gmix.script.ScriptCompiler;
import com.fengmang.gmix.script.ScriptScanner;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Standalone verification harness.
 *
 * <p>
 * Compiles a mixin script exactly the way the mod does - same compiler, same
 * sanitizer - and writes the resulting class files. This makes it possible to
 * check the bytecode without booting Minecraft, which keeps the feedback loop
 * fast while the transform is being developed.
 */
public final class Harness {

    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            System.err.println("usage: Harness <script.groovy> <scriptId> <outputDir>");
            System.exit(2);
        }

        File scriptFile = new File(args[0]);
        String scriptId = args[1];
        File outputDir = new File(args[2]);

        String text = new String(Files.readAllBytes(scriptFile.toPath()), StandardCharsets.UTF_8);
        ScriptScanner.Script script = new ScriptScanner.Script(scriptFile, scriptFile.getName(), text);

        CompileClassLoader resolvers = new CompileClassLoader(
                Harness.class.getClassLoader(),
                Harness::bytesFromClasspath,
                new LinkedHashSet<>());

        ScriptCompiler.CompilationResult result = ScriptCompiler.compile(script, scriptId, resolvers);
        if (result == null) {
            System.err.println("COMPILE FAILED");
            System.exit(1);
        }

        System.out.println("package=" + result.packageName + " classes=" + result.classes.size());

        if (!outputDir.isDirectory() && !outputDir.mkdirs()) {
            throw new IllegalStateException("Cannot create " + outputDir);
        }

        for (ScriptCompiler.CompiledClass compiled : result.classes) {
            File target = new File(outputDir, compiled.binaryName.replace('.', '/') + ".class");
            File parent = target.getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();
            Files.write(target.toPath(), compiled.bytes);
            System.out.println("  wrote " + target.getPath() + " (" + compiled.bytes.length + " bytes)");
        }

        dumpSummary(result.classes);
    }

    /** Prints the structural facts that determine whether Mixin will accept these classes. */
    private static void dumpSummary(List<ScriptCompiler.CompiledClass> classes) {
        for (ScriptCompiler.CompiledClass compiled : classes) {
            org.objectweb.asm.tree.ClassNode node = new org.objectweb.asm.tree.ClassNode();
            new org.objectweb.asm.ClassReader(compiled.bytes).accept(node, 0);

            System.out.println("--- " + node.name);
            System.out.println("    super=" + node.superName + " interfaces=" + node.interfaces);

            boolean groovyObject = false;
            for (String iface : node.interfaces) {
                if (iface.startsWith("groovy/")) groovyObject = true;
            }
            if (groovyObject) System.out.println("    !! still implements a Groovy interface");

            for (String bad : new String[] { "metaClass", "__$stMC", "$staticClassInfo", "$callSiteArray" }) {
                for (org.objectweb.asm.tree.FieldNode field : node.fields) {
                    if (bad.equals(field.name)) System.out.println("    !! leftover field " + field.name);
                }
            }

            boolean hasMixinAnnotation = false;
            List<org.objectweb.asm.tree.AnnotationNode> annotations = node.visibleAnnotations;
            if (annotations == null) annotations = node.invisibleAnnotations;
            if (annotations != null) {
                for (org.objectweb.asm.tree.AnnotationNode annotation : annotations) {
                    if ("Lorg/spongepowered/asm/mixin/Mixin;".equals(annotation.desc)) hasMixinAnnotation = true;
                }
            }
            System.out.println("    @Mixin present=" + hasMixinAnnotation);

            int invokeDynamic = 0;
            for (org.objectweb.asm.tree.MethodNode method : node.methods) {
                for (org.objectweb.asm.tree.AbstractInsnNode insn : method.instructions.toArray()) {
                    if (insn instanceof org.objectweb.asm.tree.InvokeDynamicInsnNode) invokeDynamic++;
                }
            }
            System.out.println("    invokedynamic sites=" + invokeDynamic);
            System.out.println("    methods=" + describeMethods(node));
        }
    }

    private static String describeMethods(org.objectweb.asm.tree.ClassNode node) {
        StringBuilder builder = new StringBuilder();
        for (org.objectweb.asm.tree.MethodNode method : node.methods) {
            if (builder.length() > 0) builder.append(", ");
            builder.append(method.name).append(method.desc);
        }
        return builder.toString();
    }

    /** Serves class bytes from the harness classpath. */
    private static byte[] bytesFromClasspath(String binaryName) {
        String path = binaryName.replace('.', '/') + ".class";
        try (InputStream in = Harness.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }
}
