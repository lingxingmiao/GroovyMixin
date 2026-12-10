package com.fengmang.gmix.test;

import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

/**
 * Drives the real Mixin engine over {@link TestTarget}.
 *
 * <p>
 * The point of this harness is to answer one question definitively: does a
 * script-compiled, sanitized class actually transform its target when Mixin sees
 * it? Everything else - compiling, remapping, registering - is only useful if
 * this succeeds.
 *
 * <p>
 * A control mixin written in plain Java runs first. If the control works and the
 * script mixin does not, the fault is in our pipeline. If neither works, the
 * harness itself is wrong, and that distinction saves a lot of guessing.
 */
public final class MixinApplyHarness {

    public static void main(String[] args) throws Exception {
        // Mixin's LaunchWrapper service refuses to initialise unless Launch has a
        // class loader, which normally only happens inside a real game launch.
        // Pointing it at both this directory and an optional extra directory lets
        // Mixin read the config file and the mixin classes it names.
        java.io.File here = new java.io.File(
                MixinApplyHarness.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        java.util.List<java.net.URL> roots = new java.util.ArrayList<>();
        roots.add(here.toURI().toURL());
        String extra = System.getProperty("gmix.harness.extraDir");
        if (extra != null) {
            roots.add(new java.io.File(extra).toURI().toURL());
        }
        net.minecraft.launchwrapper.Launch.classLoader =
                new net.minecraft.launchwrapper.LaunchClassLoader(roots.toArray(new java.net.URL[0]));

        // Mixin stores its global state on Launch's blackboard; without this it
        // throws a NullPointerException while registering its subsystem.
        if (net.minecraft.launchwrapper.Launch.blackboard == null) {
            net.minecraft.launchwrapper.Launch.blackboard = new java.util.HashMap<>();
        }

        MixinBootstrap.init();
        MixinEnvironment environment = MixinEnvironment.getDefaultEnvironment();
        environment.setSide(MixinEnvironment.Side.SERVER);

        System.out.println("Mixin version=" + MixinBootstrap.VERSION);

        Mixins.addConfiguration(args[0]);
        System.out.println("registered config: " + args[0]);

        // Obtain the active transformer through the public service interface
        // rather than constructing MixinTransformer, whose constructor is internal.
        MixinEnvironment.init(MixinEnvironment.Phase.DEFAULT);

        // A mixin declared for the DEFAULT phase is only applied while that phase
        // is current. Bootstrap leaves the environment in PREINIT, so advance it;
        // otherwise the config loads and nothing ever transforms.
        MixinEnvironment.getDefaultEnvironment().setOption(
                MixinEnvironment.Option.DEBUG_ALL, true);
        advanceToDefault();
        System.out.println("phase=" + MixinEnvironment.getDefaultEnvironment().getPhase());

        Object active = MixinEnvironment.getDefaultEnvironment().getActiveTransformer();
        if (!(active instanceof IMixinTransformer)) {
            System.out.println("RESULT: no active transformer (" + active + ")");
            return;
        }
        IMixinTransformer transformer = (IMixinTransformer) active;

        // Report what Mixin knows about the config up front so a silent "nothing
        // happened" can be told apart from "the config was never loaded".
        System.out.println("known configs=" + Mixins.getConfigs().size());
        for (Object config : Mixins.getConfigs()) {
            System.out.println("  config " + config);
        }

        byte[] targetBytes = readClass("com.fengmang.gmix.target.TestTarget");
        System.out.println("target bytes=" + targetBytes.length);

        byte[] transformed = transformer.transformClassBytes(
                "com.fengmang.gmix.target.TestTarget",
                "com.fengmang.gmix.target.TestTarget",
                targetBytes);

        System.out.println("transformed bytes=" + (transformed == null ? "null" : transformed.length));

        if (transformed == null || transformed.length == targetBytes.length) {
            System.out.println("RESULT: NO TRANSFORMATION");
            return;
        }

        dumpInjectedCalls(transformed);
    }

    /**
     * Advances the environment to the DEFAULT phase.
     *
     * <p>
     * {@code MixinEnvironment.gotoPhase} is not public, so this walks the internal
     * phase list the same way the launch tweaker does. Only used by the harness.
     */
    private static void advanceToDefault() {
        try {
            Class<?> phaseClass = Class.forName("org.spongepowered.asm.mixin.MixinEnvironment$Phase");
            java.lang.reflect.Field defaultField = phaseClass.getField("DEFAULT");
            Object defaultPhase = defaultField.get(null);

            java.lang.reflect.Method gotoPhase = MixinEnvironment.class
                    .getDeclaredMethod("gotoPhase", phaseClass);
            gotoPhase.setAccessible(true);

            java.lang.reflect.Field phasesField = phaseClass.getDeclaredField("phases");
            phasesField.setAccessible(true);
            @SuppressWarnings("unchecked")
            java.util.List<Object> phases = (java.util.List<Object>) phasesField.get(null);

            for (Object phase : phases) {
                if (phase == defaultPhase) {
                    gotoPhase.invoke(null, phase);
                    return;
                }
            }
            System.out.println("could not find DEFAULT phase in " + phases);
        } catch (Throwable t) {
            System.out.println("phase advance failed: " + t);
        }
    }

    private static void dumpInjectedCalls(byte[] bytes) {
        org.objectweb.asm.tree.ClassNode node = new org.objectweb.asm.tree.ClassNode();
        new org.objectweb.asm.ClassReader(bytes).accept(node, 0);

        boolean found = false;
        for (org.objectweb.asm.tree.MethodNode method : node.methods) {
            for (org.objectweb.asm.tree.AbstractInsnNode insn : method.instructions.toArray()) {
                if (insn instanceof org.objectweb.asm.tree.MethodInsnNode) {
                    org.objectweb.asm.tree.MethodInsnNode call = (org.objectweb.asm.tree.MethodInsnNode) insn;
                    if (call.owner.contains("Mixin") || call.name.startsWith("handler$")) {
                        System.out.println("  injected call in " + method.name + ": " + call.owner + "." + call.name);
                        found = true;
                    }
                }
            }
        }
        System.out.println(found ? "RESULT: TRANSFORMED - mixin applied" : "RESULT: bytes changed but no mixin call found");
    }

    private static byte[] readClass(String binaryName) throws Exception {
        String path = binaryName.replace('.', '/') + ".class";
        try (java.io.InputStream in = MixinApplyHarness.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("missing " + path);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            return out.toByteArray();
        }
    }
}
