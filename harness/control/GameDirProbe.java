import java.io.File;
import java.lang.reflect.Method;

/**
 * Verifies that the core mod can resolve the game directory without injectData.
 *
 * <p>
 * The reported bug was "game directory unknown", caused by MixinBooter asking for
 * configs before our injectData ran. This reproduces that ordering: injectData is
 * never called, so the only way to get a directory is the fallback chain.
 */
public final class GameDirProbe {

    public static void main(String[] args) throws Exception {
        Class<?> core = Class.forName("com.fengmang.gmix.core.GroovyMixinCore");

        Method getGameDir = core.getMethod("getGameDirectory");
        Object resolved = getGameDir.invoke(null);
        System.out.println("resolved without injectData: " + resolved);

        if (resolved == null) {
            System.out.println("RESULT: FAILED - still null");
            return;
        }

        File dir = (File) resolved;
        System.out.println("  exists=" + dir.isDirectory());
        System.out.println("  has mods=" + new File(dir, "mods").isDirectory());
        System.out.println("  has config=" + new File(dir, "config").isDirectory());

        // The whole point is that this now works before injectData.
        Method getConfigs = core.getMethod("getMixinConfigs");
        Object configs = getConfigs.invoke(core.getDeclaredConstructor().newInstance());
        System.out.println("getMixinConfigs returned: " + configs);
        System.out.println("RESULT: PASS - directory resolved and configs queried");
    }
}
