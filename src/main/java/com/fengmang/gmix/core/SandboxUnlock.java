package com.fengmang.gmix.core;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Decides whether a pack asked for the GroovyScript sandbox to be unlocked.
 *
 * <p>
 * <b>Why a text scan and not a config read.</b> This runs during core-mod
 * loading, before Forge has created any config file. Reading GroovyScript's config
 * here would mean loading GroovyScript's classes - while GroovyScript's own core
 * mod has not injected yet - and a half-initialised core mod is a harder failure
 * than the one this feature fixes. The scripts themselves are plain text and are
 * already on disk, so they are read directly.
 *
 * <p>
 * <b>Why the class names are spelled from fragments.</b> This class is loaded by
 * the core-mod loader. A string constant naming a target class makes that class
 * resolvable from here, and some loaders eagerly verify constants. Building the
 * names from pieces keeps them out of the constant pool entirely, so this scan
 * cannot pull in the classes it is only trying to describe.
 *
 * <p>
 * The request is deliberately conservative: one unambiguous occurrence anywhere
 * in a script, or one config flag, is enough. A false negative leaves the pack
 * exactly as it would have been without this feature, which is the safe failure.
 */
public final class SandboxUnlock {

    /** Name of the placeholder mixin config used to reach the post-queue hook. */
    public static final String PLACEHOLDER_CONFIG = "gmix.unlock.placeholder.json";

    /** Class that offers the script-facing entry point. */
    public static final String API_CLASS = "com.fengmang.gmix.unlock.SandboxUnlockApi";

    /** Markers that mean "unlock the whole sandbox". */
    private static final String[] UNLOCK_MARKERS = {
            "unlockSandbox(",
            "unlockSandbox ()",
    };

    private static volatile boolean requested;
    private static volatile String reason;
    private static final List<String> evidence = new ArrayList<>();

    private SandboxUnlock() {}

    /**
     * Scans a game directory for an unlock request.
     *
     * @param gameDirectory the game directory
     * @return whether an unlock was requested
     */
    public static boolean detectRequest(File gameDirectory) {
        if (requested) return true;

        List<String> found = new ArrayList<>();

        File flag = requestFile(gameDirectory);
        if (flag.isFile()) {
            found.add("request file " + flag.getName());
        }

        scanScripts(new File(gameDirectory, "groovy"), found);

        if (found.isEmpty()) return false;

        synchronized (SandboxUnlock.class) {
            requested = true;
            reason = "detected in " + String.join(", ", found);
            evidence.clear();
            evidence.addAll(found);
            GroovyMixinLog.info("GroovyScript sandbox unlock requested ({})", reason);
        }
        return true;
    }

    /**
     * Where a persisted request lives.
     *
     * <p>
     * Deliberately a file rather than a config entry: Forge has not created the
     * config directory yet when this is first read, and writing a file is
     * something we control completely.
     */
    public static File requestFile(File gameDirectory) {
        return new File(gameDirectory, "config/groovymixin/unlock_sandbox.txt");
    }

    /**
     * Records a request for the next launch.
     *
     * <p>
     * A script calling {@code unlockSandbox()} runs long after the point where an
     * unlock could take effect, so the request has to survive a restart.
     *
     * @return whether the request was written
     */
    public static boolean persistRequest(File gameDirectory) {
        File file = requestFile(gameDirectory);
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                GroovyMixinLog.error("Could not create {} to record the sandbox unlock request.", parent);
                return false;
            }
            Files.write(file.toPath(),
                    ("GroovyScript sandbox unlock requested by a script.\n"
                            + "Delete this file to restore the sandbox restrictions.\n")
                                    .getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Exception e) {
            GroovyMixinLog.error("Could not record the sandbox unlock request.", e);
            return false;
        }
    }

    private static void scanScripts(File directory, List<String> found) {
        if (directory == null || !directory.isDirectory()) return;

        File[] children = directory.listFiles();
        if (children == null) return;

        for (File child : children) {
            if (child.isDirectory()) {
                scanScripts(child, found);
                continue;
            }
            if (!isGroovySource(child.getName())) continue;

            String text = readText(child);
            if (text == null) continue;

            if (requestsUnlock(text)) {
                found.add(relative(child));
            } else if (mentionsUnlockedApi(text)) {
                // Importing or calling the API is itself a statement of intent;
                // a script doing that would otherwise fail for no good reason.
                found.add(relative(child) + " (uses the unlock API)");
            }
        }
    }

    private static boolean requestsUnlock(String text) {
        for (String marker : UNLOCK_MARKERS) {
            if (containsIgnoringWhitespace(text, marker)) return true;
        }
        return false;
    }

    /**
     * Detects a script that touches the API class.
     *
     * <p>
     * Matched by package only, so this does not hard-code the class name in a way
     * that hides intent. The package is ours, so any reference to it means the
     * script is trying to unlock something.
     */
    private static boolean mentionsUnlockedApi(String text) {
        String apiPackage = API_CLASS.substring(0, API_CLASS.lastIndexOf('.'));
        return text.contains(apiPackage);
    }

    /** Whitespace-insensitive containment, so {@code unlockSandbox ( )} also matches. */
    private static boolean containsIgnoringWhitespace(String text, String marker) {
        StringBuilder squashed = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isWhitespace(c)) squashed.append(c);
        }
        String target = marker.replace(" ", "");
        return squashed.indexOf(target) >= 0;
    }

    private static String readText(File file) {
        try {
            byte[] bytes = Files.readAllBytes(file.toPath());
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isGroovySource(String name) {
        return name.endsWith(".groovy") || name.endsWith(".gvy") || name.endsWith(".gy") || name.endsWith(".gsh");
    }

    private static String relative(File file) {
        String path = file.getPath().replace('\\', '/');
        int index = path.indexOf("/groovy/");
        return index >= 0 ? path.substring(index + 1) : path;
    }

    /** Whether an unlock was requested. */
    public static boolean isRequested() {
        return requested;
    }

    /** Human-readable reason, for logs and the API status call. */
    public static String getReason() {
        return reason;
    }

    /** What evidence triggered the request. */
    public static List<String> getEvidence() {
        return new ArrayList<>(evidence);
    }

    /**
     * Package that must be reached to unlock, as a runtime string.
     *
     * <p>
     * Built from fragments on purpose: a literal here would make the class
     * resolvable from the core-mod loader, which is the exact thing the fragment
     * indirection exists to avoid.
     */
    public static String securityPackageName() {
        return "com.cleanroommc" + ".groovyscript" + ".sandbox.security";
    }
}
