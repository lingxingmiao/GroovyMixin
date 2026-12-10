package com.fengmang.gmix.test;

import java.io.File;

/**
 * Checks the unlock request detection on its own.
 *
 * <p>
 * The mixin plugin refuses every mixin unless a request is detected, so a silent
 * detection failure looks exactly like a broken mixin. This isolates the two.
 */
public final class DetectHarness {

    public static void main(String[] args) {
        File gameDir = new File(args[0]);
        System.out.println("game dir: " + gameDir.getAbsolutePath());
        System.out.println("exists: " + gameDir.isDirectory());

        File flag = com.fengmang.gmix.core.SandboxUnlock.requestFile(gameDir);
        System.out.println("request file: " + flag.getPath() + " exists=" + flag.isFile());

        boolean requested = com.fengmang.gmix.core.SandboxUnlock.detectRequest(gameDir);
        System.out.println("requested: " + requested);
        System.out.println("reason: " + com.fengmang.gmix.core.SandboxUnlock.getReason());
        System.out.println("evidence: " + com.fengmang.gmix.core.SandboxUnlock.getEvidence());
    }
}
