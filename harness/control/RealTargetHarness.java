package com.fengmang.gmix.test;

import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

/**
 * Applies a mixin to a real target class from a jar.
 *
 * <p>
 * The self-contained tests prove the pipeline works on a synthetic class. This
 * one proves it on the class a pack actually cares about - here NuclearCraft's
 * {@code Multiblock} - so success means the script's injection point really does
 * resolve against the shipped bytecode.
 */
public final class RealTargetHarness {

    public static void main(String[] args) throws Exception {
        String configName = args[0];
        String targetClass = args[1];
        String targetJar = args[2];

        java.io.File here = new java.io.File(
                RealTargetHarness.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        java.util.List<java.net.URL> roots = new java.util.ArrayList<>();
        roots.add(here.toURI().toURL());
        roots.add(new java.io.File(targetJar).toURI().toURL());
        String extra = System.getProperty("gmix.harness.extraDir");
        if (extra != null) roots.add(new java.io.File(extra).toURI().toURL());

        net.minecraft.launchwrapper.Launch.classLoader =
                new net.minecraft.launchwrapper.LaunchClassLoader(roots.toArray(new java.net.URL[0]));
        if (net.minecraft.launchwrapper.Launch.blackboard == null) {
            net.minecraft.launchwrapper.Launch.blackboard = new java.util.HashMap<>();
        }

        MixinBootstrap.init();
        MixinEnvironment.init(MixinEnvironment.Phase.DEFAULT);
        advanceToDefault();

        Mixins.addConfiguration(configName);
        System.out.println("registered config: " + configName);

        Object active = MixinEnvironment.getDefaultEnvironment().getActiveTransformer();
        if (!(active instanceof IMixinTransformer)) {
            System.out.println("RESULT: no active transformer");
            return;
        }
        IMixinTransformer transformer = (IMixinTransformer) active;

        byte[] targetBytes = net.minecraft.launchwrapper.Launch.classLoader.getClassBytes(targetClass);
        if (targetBytes == null) {
            System.out.println("RESULT: target class not readable: " + targetClass);
            return;
        }
        System.out.println("target " + targetClass + " bytes=" + targetBytes.length);

        byte[] transformed = transformer.transformClassBytes(targetClass, targetClass, targetBytes);
        if (transformed == null || transformed.length == targetBytes.length) {
            System.out.println("RESULT: NO TRANSFORMATION");
            return;
        }
        System.out.println("transformed bytes=" + transformed.length);

        org.objectweb.asm.tree.ClassNode node = new org.objectweb.asm.tree.ClassNode();
        new org.objectweb.asm.ClassReader(transformed).accept(node, 0);

        boolean injected = false;
        boolean accessor = false;
        for (org.objectweb.asm.tree.MethodNode method : node.methods) {
            if (method.name.startsWith("handler$")) injected = true;
            if (method.name.contains("ReferenceCoord")) accessor = true;
        }
        System.out.println("handler methods injected=" + injected);
        System.out.println("accessor merged=" + accessor);
        System.out.println(injected ? "RESULT: TRANSFORMED - script mixin applied to real target"
                : "RESULT: bytes changed but no handler found");
    }

    private static void advanceToDefault() {
        try {
            Class<?> phaseClass = Class.forName("org.spongepowered.asm.mixin.MixinEnvironment$Phase");
            Object defaultPhase = phaseClass.getField("DEFAULT").get(null);
            java.lang.reflect.Method gotoPhase = MixinEnvironment.class.getDeclaredMethod("gotoPhase", phaseClass);
            gotoPhase.setAccessible(true);
            java.lang.reflect.Field phasesField = phaseClass.getDeclaredField("phases");
            phasesField.setAccessible(true);
            @SuppressWarnings("unchecked")
            java.util.List<Object> phases = (java.util.List<Object>) phasesField.get(null);
            for (Object phase : phases) {
                if (phase == defaultPhase) {
                    // Walk through every preceding phase so Mixin runs its PREINIT/INIT work.
                    for (Object each : phases) {
                        gotoPhase.invoke(null, each);
                        if (each == defaultPhase) break;
                    }
                    return;
                }
            }
        } catch (Throwable t) {
            System.out.println("phase advance failed: " + t);
        }
    }
}
