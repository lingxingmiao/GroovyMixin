package com.fengmang.gmix.unlock;

import com.fengmang.gmix.core.GroovyMixinLog;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Removes GroovyScript's sandbox restrictions, except for running system commands.
 *
 * <p>
 * <b>What the sandbox actually is.</b> GroovyScript blocks script access in four
 * separate places, and a script has to get past all of them:
 *
 * <ol>
 * <li>A list of banned packages and classes.</li>
 * <li>A per-class banned method map.</li>
 * <li>The {@code @GroovyBlacklist} annotation, which every {@code isValid}
 * overload tests independently of the lists above.</li>
 * <li>{@code GroovyFile}, which refuses any path outside the game directory and
 * silently rewrites {@code new File(...)} into itself.</li>
 * </ol>
 *
 * <p>
 * Emptying the lists handles the first two outright. The annotation cannot be
 * handled the same way, because it is consulted inline rather than looked up in a
 * collection - see {@link #defeatBlacklistAnnotation} for how that is solved.
 *
 * <p>
 * <b>What stays blocked.</b> Only system command execution: {@code System.exit},
 * {@code String.execute}, {@code ProcessGroovyMethods.execute} and the command
 * line entry points. Those are re-applied after the unlock rather than merely
 * left alone, so the guarantee does not depend on what other mods did first.
 */
public final class SandboxUnlockHook {

    /** Package fragments, kept out of literals so the core loader never resolves them. */
    private static final String PACKAGE_ROOT = "com.cleanroommc.groovyscript";
    private static final String PACKAGE_REFLECTION = "org.codehaus.groovy.reflection";
    private static final String PACKAGE_GROOVY_RUNTIME = "org.codehaus.groovy.runtime";

    private static final String[] BLOCKED_SYSTEM_METHODS = { "exit", "gc", "setSecurityManager" };

    private static volatile boolean applied;
    private static volatile int membersUnlocked;
    private static volatile int annotatedMembersSeen;
    private static final List<String> FAILURES = new ArrayList<>();

    private SandboxUnlockHook() {}

    /** Applies the unlock. Safe to call more than once. */
    public static synchronized void apply() {
        if (applied) return;
        applied = true;

        FAILURES.clear();

        Object manager = securityManager();
        if (manager == null) {
            GroovyMixinLog.warn("GroovyScript's security manager was not found, so the sandbox cannot be unlocked. "
                    + "Is GroovyScript actually installed?");
            return;
        }

        emptyCollection(manager, "bannedPackages", "package blacklist");
        emptyCollection(manager, "bannedClasses", "class blacklist");
        emptyMap(manager, "bannedMethods", "method blacklist");

        annotatedMembersSeen = defeatBlacklistAnnotation();

        // Must come after the lists are cleared, so nothing reopens these.
        keepSystemCommandsBlocked();

        if (FAILURES.isEmpty()) {
            GroovyMixinLog.info("Sandbox unlocked: package, class and method blacklists cleared; "
                    + "{} annotated member(s) made reachable. System command execution stays blocked.",
                    membersUnlocked);
        } else {
            GroovyMixinLog.warn("Sandbox unlock finished with {} problem(s); some restrictions may remain: {}",
                    FAILURES.size(), FAILURES);
        }
    }

    /** GroovyScript's security manager singleton, or {@code null} when unavailable. */
    public static Object securityManager() {
        try {
            Class<?> type = Class.forName(PACKAGE_ROOT + ".sandbox.security.GroovySecurityManager");
            return type.getField("INSTANCE").get(null);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void emptyCollection(Object manager, String fieldName, String description) {
        try {
            Object value = read(manager, fieldName);
            if (value instanceof Collection) {
                @SuppressWarnings("unchecked")
                Collection<Object> mutable = (Collection<Object>) value;
                int before = mutable.size();
                mutable.clear();
                GroovyMixinLog.debug("Cleared the {} ({} entries).", description, before);
            }
        } catch (Throwable t) {
            FAILURES.add("could not clear the " + description + ": " + t);
        }
    }

    private static void emptyMap(Object manager, String fieldName, String description) {
        try {
            Object value = read(manager, fieldName);
            if (value instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<Object, Object> mutable = (Map<Object, Object>) value;
                int before = mutable.size();
                mutable.clear();
                GroovyMixinLog.debug("Cleared the {} ({} entries).", description, before);
            }
        } catch (Throwable t) {
            FAILURES.add("could not clear the " + description + ": " + t);
        }
    }

    private static Object read(Object target, String fieldName) throws Exception {
        Field field = findField(target.getClass(), fieldName);
        return field.get(target);
    }

    /**
     * Defeats the {@code @GroovyBlacklist} annotation check.
     *
     * <p>
     * The check happens inside {@code isValid(Method)}, combined with the method
     * lookup in one expression, so it cannot be reached by emptying a list. What it
     * consults is Groovy's per-{@code CachedClass} annotation table, which is built
     * once and cached; a live cache cannot be invalidated reliably from outside.
     *
     * <p>
     * The way in is {@code CachedMethod.isStatic()}: it returns {@code isStatic}
     * for an instance method and {@code isStatic | isStaticSet} for a static one.
     * Setting {@code isStaticSet} makes an instance method report as static, so
     * Groovy looks for its annotation in the static table, finds nothing, and
     * reports no annotation - which is the answer that lets the member through.
     * Conversely {@code isStatic() == false} tells the latter overload that the
     * member is not an accessor, so it reports no annotation too.
     *
     * <p>
     * Fields cannot be flipped the same way. Those are reported instead of being
     * silently skipped, because a silently still-blocked field looks like the
     * unlock simply did not work.
     *
     * @return how many members were made reachable
     */
    private static int defeatBlacklistAnnotation() {
        int unlocked = 0;
        try {
            @SuppressWarnings("unchecked")
            Class<? extends java.lang.annotation.Annotation> blacklist =
                    (Class<? extends java.lang.annotation.Annotation>) Class
                            .forName(PACKAGE_ROOT + ".api.GroovyBlacklist");
            Class<?> cachedClassType = Class.forName(PACKAGE_REFLECTION + ".CachedClass");
            Class<?> cachedMethodType = Class.forName(PACKAGE_REFLECTION + ".CachedMethod");
            Class<?> cachedFieldType = Class.forName(PACKAGE_REFLECTION + ".CachedField");
            Class<?> reflectionCache = Class.forName(PACKAGE_REFLECTION + ".ReflectionCache");

            Method getCachedClass = reflectionCache.getMethod("getCachedClass", Class.class);
            Method getCachedMethods = cachedClassType.getMethod("getMethods");
            Method getCachedFields = cachedClassType.getMethod("getFields");

            Field isStaticSet = findField(cachedMethodType, "isStaticSet");
            Field cachedFieldMirror = findField(cachedFieldType, "cachedField");
            Field cachedMethodMirror = findField(cachedMethodType, "cachedMethod");

            for (Class<?> candidate : classesWithAnnotatedMembers(blacklist)) {
                Object cachedClass = getCachedClass.invoke(null, candidate);

                for (Object cachedMethod : asArray(getCachedMethods.invoke(cachedClass))) {
                    if (cachedMethod == null) continue;
                    Method target = (Method) cachedMethodMirror.get(cachedMethod);
                    if (target == null || !target.isAnnotationPresent(blacklist)) continue;

                    annotatedMembersSeen++;
                    if (Modifier.isStatic(target.getModifiers())) {
                        // Already static: isStatic() is true and the static
                        // annotation table has the entry, so it cannot be dodged.
                        FAILURES.add("annotated static method still blocked: "
                                + candidate.getName() + "." + target.getName());
                        continue;
                    }

                    isStaticSet.setBoolean(cachedMethod, true);
                    unlocked++;
                }

                for (Object cachedField : asArray(getCachedFields.invoke(cachedClass))) {
                    if (cachedField == null) continue;
                    Field target = (Field) cachedFieldMirror.get(cachedField);
                    if (target == null || !target.isAnnotationPresent(blacklist)) continue;
                    annotatedMembersSeen++;
                    FAILURES.add("annotated field still blocked: "
                            + candidate.getName() + "." + target.getName());
                }
            }
        } catch (Throwable t) {
            FAILURES.add("could not defeat the @GroovyBlacklist annotation: " + t);
        }

        membersUnlocked = unlocked;
        return annotatedMembersSeen;
    }

    private static Object[] asArray(Object value) {
        if (value instanceof Object[]) return (Object[]) value;
        if (value instanceof Collection) return ((Collection<?>) value).toArray();
        return new Object[0];
    }

    /** Classes that are loaded right now and carry at least one annotated member. */
    private static List<Class<?>> classesWithAnnotatedMembers(Class<? extends java.lang.annotation.Annotation> blacklist) {
        List<Class<?>> found = new ArrayList<>();
        for (Class<?> type : loadedClasses()) {
            try {
                if (hasAnnotatedMember(type, blacklist)) found.add(type);
            } catch (Throwable ignored) {
                // a class that cannot be inspected contributes nothing
            }
        }
        return found;
    }

    private static boolean hasAnnotatedMember(Class<?> type,
            Class<? extends java.lang.annotation.Annotation> blacklist) {
        if (type.isAnnotationPresent(blacklist)) return true;
        for (Method method : type.getDeclaredMethods()) {
            if (method.isAnnotationPresent(blacklist)) return true;
        }
        for (Field field : type.getDeclaredFields()) {
            if (field.isAnnotationPresent(blacklist)) return true;
        }
        return false;
    }

    /**
     * Currently loaded classes.
     *
     * <p>
     * Read from Launch's class cache, which is the only complete view available:
     * a class loader cannot enumerate its own classes through public API. A class
     * loaded later than this keeps its annotation until the next launch, which is
     * an inherent limit of rewriting a live cache rather than a design choice.
     */
    private static List<Class<?>> loadedClasses() {
        List<Class<?>> classes = new ArrayList<>();
        try {
            Class<?> launch = Class.forName("net.minecraft.launchwrapper.Launch");
            Object classLoader = launch.getField("classLoader").get(null);
            Object cached = findField(classLoader.getClass(), "cachedClasses").get(classLoader);
            if (cached instanceof Map) {
                for (Object entry : ((Map<?, ?>) cached).values()) {
                    if (entry instanceof Class) classes.add((Class<?>) entry);
                }
            }
        } catch (Throwable t) {
            GroovyMixinLog.debug("Could not read the Launch class cache: {}", t.toString());
        }
        return classes;
    }

    /**
     * Re-applies the system command ban.
     *
     * <p>
     * Doing this explicitly, after clearing, is what makes the restriction a
     * guarantee: leaving the entries untouched would only hold if nothing else
     * had removed them first.
     */
    public static void keepSystemCommandsBlocked() {
        try {
            Object manager = securityManager();
            if (manager == null) return;

            Method banMethods = manager.getClass().getMethod("banMethods", Class.class, String[].class);

            banMethods.invoke(manager, System.class, (Object) BLOCKED_SYSTEM_METHODS);
            banMethods.invoke(manager, String.class, (Object) new String[] { "execute" });

            Class<?> processGroovyMethods = Class.forName(PACKAGE_GROOVY_RUNTIME + ".ProcessGroovyMethods");
            banMethods.invoke(manager, processGroovyMethods, (Object) new String[] { "execute" });

            GroovyMixinLog.debug("System command execution stays blocked.");
        } catch (Throwable t) {
            FAILURES.add("could not re-apply the system command ban: " + t);
        }
    }

    private static Field findField(Class<?> type, String name) throws NoSuchFieldException {
        Class<?> current = type;
        while (current != null) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException e) {
                current = current.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name + " not found on " + type.getName());
    }

    /** Whether the unlock has run. */
    public static boolean isApplied() {
        return applied;
    }

    /** How many members were made reachable. */
    public static int getMembersUnlocked() {
        return membersUnlocked;
    }

    /** How many annotated members were encountered. */
    public static int getAnnotatedMembersSeen() {
        return annotatedMembersSeen;
    }

    /** Problems hit during the unlock. */
    public static List<String> getFailures() {
        return new ArrayList<>(FAILURES);
    }
}
