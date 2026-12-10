import com.fengmang.gmix.core.SandboxUnlock;
import com.fengmang.gmix.unlock.SandboxUnlockMixinPlugin;

/**
 * Isolates the mixin plugin's decision from the Mixin engine.
 *
 * <p>
 * When Mixin reports "Prepared 0 mixins", the cause is either the plugin refusing
 * them or Mixin failing to load them. Asking the plugin directly tells the two
 * apart in one step, instead of guessing from the engine's summary line.
 */
public final class PluginProbe {

    public static void main(String[] args) {
        System.out.println("requested before detect: " + SandboxUnlock.isRequested());

        String gameDir = System.getProperty("gmix.harness.gameDir");
        if (gameDir != null) {
            boolean detected = SandboxUnlock.detectRequest(new java.io.File(gameDir));
            System.out.println("detected: " + detected + " reason=" + SandboxUnlock.getReason());
        }
        System.out.println("requested after detect: " + SandboxUnlock.isRequested());

        SandboxUnlockMixinPlugin plugin = new SandboxUnlockMixinPlugin();
        plugin.onLoad("com.fengmang.gmix.unlock.mixin");

        System.out.println("shouldApply(GroovySecurityManagerMixin)="
                + plugin.shouldApplyMixin(
                        "com.cleanroommc.groovyscript.sandbox.security.GroovySecurityManager",
                        "com.fengmang.gmix.unlock.mixin.GroovySecurityManagerMixin"));
        System.out.println("shouldApply(GroovyFilePathMixin)="
                + plugin.shouldApplyMixin(
                        "com.cleanroommc.groovyscript.helper.GroovyFile",
                        "com.fengmang.gmix.unlock.mixin.GroovyFilePathMixin"));
    }
}
