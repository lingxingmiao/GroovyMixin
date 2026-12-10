import com.fengmang.gmix.unlock.SandboxUnlockMixinPlugin;

/**
 * Instantiates the mixin plugin directly.
 *
 * <p>
 * Mixin reports a plugin problem only by dropping the config, so nothing explains
 * why. Running the plugin's own entry points here surfaces the real error.
 */
public final class PluginProbe2 {

    public static void main(String[] args) throws Exception {
        System.out.println("gameDir prop = " + System.getProperty("gmix.gameDir"));
        System.out.println("user.dir     = " + System.getProperty("user.dir"));

        SandboxUnlockMixinPlugin plugin = new SandboxUnlockMixinPlugin();
        plugin.onLoad("com.fengmang.gmix.unlock.mixin");

        System.out.println("shouldApply = " + plugin.shouldApplyMixin(
                "com.cleanroommc.groovyscript.sandbox.security.GroovySecurityManager",
                "com.fengmang.gmix.unlock.mixin.GroovySecurityManagerMixin"));
    }
}
