package com.fengmang.gmix.test;

import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Applies the sandbox-unlock mixins to the real GroovyScript classes.
 *
 * <p>
 * What this verifies is the part that cannot be checked by reading code: that
 * Mixin accepts the generated unlock config and that every injection point
 * resolves against the shipped GroovyScript bytecode. A wrong method descriptor
 * fails here instead of silently doing nothing in a real game.
 *
 * <p>
 * Target bytes are read straight from the jars on the classpath. The question is
 * whether Mixin can transform those bytes, not whether a particular launch-loader
 * lookup path works; mixing the two would make a transport problem look like a
 * mixin problem.
 */
public final class UnlockHarness {

    private static final List<File> JARS = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        File here = new File(UnlockHarness.class.getProtectionDomain().getCodeSource().getLocation().toURI());

        List<URL> roots = new ArrayList<>();
        roots.add(here.toURI().toURL());

        String extra = System.getProperty("gmix.harness.extraDir");
        if (extra != null) roots.add(new File(extra).toURI().toURL());

        String classpath = System.getProperty("java.class.path");
        if (classpath != null) {
            for (String entry : classpath.split(File.pathSeparator)) {
                File file = new File(entry);
                if (!file.exists()) continue;
                roots.add(file.toURI().toURL());
                if (file.isFile() && entry.toLowerCase().endsWith(".jar")) JARS.add(file);
            }
        }

        net.minecraft.launchwrapper.Launch.classLoader =
                new net.minecraft.launchwrapper.LaunchClassLoader(roots.toArray(new URL[0]));
        if (net.minecraft.launchwrapper.Launch.blackboard == null) {
            net.minecraft.launchwrapper.Launch.blackboard = new java.util.HashMap<>();
        }

        // The mixin plugin only lets the unlock through when a request exists, so
        // the detection step has to run exactly as it would during a real launch.
        String gameDir = System.getProperty("gmix.harness.gameDir");
        if (gameDir != null) {
            boolean requested = com.fengmang.gmix.core.SandboxUnlock.detectRequest(new File(gameDir));
            System.out.println("unlock requested: " + requested
                    + " (" + com.fengmang.gmix.core.SandboxUnlock.getReason() + ")");
        }

        MixinBootstrap.init();
        MixinEnvironment.init(MixinEnvironment.Phase.DEFAULT);
        advanceToDefault();

        Mixins.addConfiguration(args[0]);
        System.out.println("registered config: " + args[0]);

        Object active = MixinEnvironment.getDefaultEnvironment().getActiveTransformer();
        if (!(active instanceof IMixinTransformer)) {
            System.out.println("RESULT: no active transformer");
            return;
        }
        IMixinTransformer transformer = (IMixinTransformer) active;

        boolean allApplied = true;
        for (int i = 1; i < args.length; i++) {
            allApplied &= applyTo(transformer, args[i]);
        }

        System.out.println(allApplied
                ? "RESULT: TRANSFORMED - every unlock mixin applied"
                : "RESULT: FAILED - at least one unlock mixin did not apply");
    }

    private static boolean applyTo(IMixinTransformer transformer, String targetClass) {
        try {
            byte[] original = readFromJars(targetClass);
            if (original == null) {
                System.out.println("  " + targetClass + ": class not found in any jar");
                return false;
            }

            byte[] transformed = transformer.transformClassBytes(targetClass, targetClass, original);
            boolean changed = transformed != null && transformed.length != original.length;
            System.out.println("  " + targetClass + ": " + original.length + " -> "
                    + (transformed == null ? "null" : transformed.length) + (changed ? "  APPLIED" : "  unchanged"));
            return changed;
        } catch (Throwable t) {
            System.out.println("  " + targetClass + ": FAILED - " + t);
            Throwable cause = t.getCause();
            if (cause != null) System.out.println("      cause: " + cause);
            return false;
        }
    }

    private static byte[] readFromJars(String binaryName) {
        String path = binaryName.replace('.', '/') + ".class";
        for (File jar : JARS) {
            try (ZipFile zip = new ZipFile(jar)) {
                ZipEntry entry = zip.getEntry(path);
                if (entry == null) continue;
                try (InputStream in = zip.getInputStream(entry)) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
                    return out.toByteArray();
                }
            } catch (Exception ignored) {
                // not a readable archive
            }
        }
        return null;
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
            List<Object> phases = (List<Object>) phasesField.get(null);
            for (Object phase : phases) {
                gotoPhase.invoke(null, phase);
                if (phase == defaultPhase) return;
            }
        } catch (Throwable t) {
            System.out.println("phase advance failed: " + t);
        }
    }
}
