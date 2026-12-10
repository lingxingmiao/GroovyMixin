import com.fengmang.gmix.script.ClassByteRenamer;

import java.io.File;
import java.util.zip.ZipFile;

/**
 * Verifies the rename step that makes obfuscated bytes usable under a readable name.
 *
 * <p>
 * {@code defineClass} refuses bytes whose internal name differs from the requested
 * name, and that mismatch is exactly what happens when Minecraft bytes are read
 * under their obfuscated name. This checks that the rename produces a class whose
 * own name matches, which is the condition for {@code defineClass} to accept it.
 */
public final class RenameProbe {

    public static void main(String[] args) throws Exception {
        String jarPath = args[0];
        String entryName = args[1];
        String targetBinary = args[2];

        byte[] original;
        try (ZipFile zip = new ZipFile(new File(jarPath))) {
            java.util.zip.ZipEntry entry = zip.getEntry(entryName);
            if (entry == null) {
                System.out.println("RESULT: FAILED - " + entryName + " not in jar");
                return;
            }
            try (java.io.InputStream in = zip.getInputStream(entry)) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int r;
                while ((r = in.read(buf)) != -1) out.write(buf, 0, r);
                original = out.toByteArray();
            }
        }

        String actual = new org.objectweb.asm.ClassReader(original).getClassName();
        System.out.println("bytes internal name : " + actual);
        System.out.println("requested binary    : " + targetBinary);

        byte[] renamed = ClassByteRenamer.renameTo(original, targetBinary);
        String after = new org.objectweb.asm.ClassReader(renamed).getClassName();
        System.out.println("after rename        : " + after);

        String expected = targetBinary.replace('.', '/');
        boolean ok = expected.equals(after);

        // The defining loader is the real test: a mismatch throws here.
        if (ok) {
            try {
                new ProbeLoader().define(targetBinary, renamed);
                System.out.println("defineClass         : accepted");
            } catch (Throwable t) {
                System.out.println("defineClass         : rejected - " + t);
                ok = false;
            }
        }

        System.out.println(ok
                ? "RESULT: PASS - bytes are self-consistent under the readable name"
                : "RESULT: FAILED");
    }

    /** Minimal loader, only used to check that defineClass accepts the bytes. */
    private static final class ProbeLoader extends ClassLoader {
        Class<?> define(String name, byte[] bytes) {
            return defineClass(name, bytes, 0, bytes.length);
        }
    }
}
