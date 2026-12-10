package com.fengmang.gmix.unlock;

import com.fengmang.gmix.core.GroovyMixinLog;
import com.fengmang.gmix.core.SandboxUnlock;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * The script-facing entry point for unlocking GroovyScript's sandbox.
 *
 * <pre>
 * unlockSandbox()
 * </pre>
 *
 * <p>
 * <b>Why this cannot take effect immediately.</b> A script asking for an unlock
 * runs in {@code postInit} or later, by which point the game has already loaded
 * the classes the sandbox was guarding. The restrictions can only be lifted
 * before any class is transformed, so a call made now applies from the next
 * launch - and the request is recorded on disk so that launch can honour it.
 *
 * <p>
 * This is stated plainly rather than hidden, because silently doing nothing would
 * be worse: a script would keep failing and the pack author would have no way to
 * tell whether the call was wrong or just early.
 *
 * <p>
 * The alternative of unlocking everything unconditionally was rejected: Groovy
 * Script's sandbox exists so that a script from a downloaded pack cannot rewrite
 * the user's disk or reach into the JVM. Making that the default would be a
 * surprise to every pack author who relies on the boundary, so it has to be asked
 * for.
 */
public final class SandboxUnlockApi {

    private SandboxUnlockApi() {}

    /**
     * Requests that the sandbox be unlocked on the next launch.
     *
     * @return a message describing the outcome
     */
    public static String unlockSandbox() {
        if (SandboxUnlockHook.isApplied()) {
            return "Sandbox is already unlocked for this session.";
        }

        File gameDirectory = com.fengmang.gmix.core.GroovyMixinCore.getGameDirectory();
        if (gameDirectory == null) {
            return "Cannot determine the game directory, so the unlock cannot be persisted.";
        }

        boolean recorded = SandboxUnlock.persistRequest(gameDirectory);
        if (!recorded) {
            return "The unlock request could not be saved to disk; see the log for details.";
        }

        GroovyMixinLog.info("Sandbox unlock requested from a script; it will take effect on the next launch.");
        return "Sandbox unlock requested. Restart the game for it to take effect.";
    }

    /** Whether the sandbox is currently unlocked. */
    public static boolean isSandboxUnlocked() {
        return SandboxUnlockHook.isApplied();
    }

    /** Whether a request is on disk waiting for the next launch. */
    public static boolean isUnlockPending() {
        File gameDirectory = com.fengmang.gmix.core.GroovyMixinCore.getGameDirectory();
        return gameDirectory != null && SandboxUnlock.requestFile(gameDirectory).isFile();
    }

    /** A short summary of the current state, for printing from a script. */
    public static String sandboxStatus() {
        if (SandboxUnlockHook.isApplied()) {
            int unlocked = SandboxUnlockHook.getMembersUnlocked();
            List<String> failures = SandboxUnlockHook.getFailures();
            String base = "unlocked (" + unlocked + " annotated member(s) made reachable)";
            return failures.isEmpty() ? base : base + ", " + failures.size() + " problem(s): " + failures;
        }
        if (isUnlockPending()) return "unlock pending, takes effect on the next launch";
        return "locked";
    }

    /**
     * What the unlock deliberately keeps blocked.
     *
     * <p>
     * Exposed so a pack author can check rather than guess.
     */
    public static List<String> stillBlocked() {
        List<String> blocked = new ArrayList<>();
        blocked.add("System.exit");
        blocked.add("System.gc");
        blocked.add("System.setSecurityManager");
        blocked.add("String.execute");
        blocked.add("ProcessGroovyMethods.execute");
        return blocked;
    }
}
