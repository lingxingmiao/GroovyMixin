import java.lang.reflect.Method;

/**
 * Asks the real GroovyScript security manager whether HTTP is blocked.
 *
 * <p>
 * "Can scripts use HTTP" is decided by the same gate every member access goes
 * through, so the honest answer comes from asking that gate about the exact
 * members an HTTP call uses, rather than reading the source and guessing.
 *
 * <p>
 * The control cases matter: {@code System.exit} must still come back blocked. If
 * those reported allowed too, the probe would be measuring nothing.
 */
public final class HttpProbe {

    public static void main(String[] args) throws Exception {
        Class<?> managerType = Class.forName(
                "com.cleanroommc" + ".groovyscript" + ".sandbox.security.GroovySecurityManager");
        Object manager = managerType.getField("INSTANCE").get(null);

        Method isValidMethod = managerType.getMethod("isValid", Method.class);
        Method isValidClass = managerType.getMethod("isValid", Class.class);
        Method isValidPackage = managerType.getMethod("isValidPackage", String.class);

        System.out.println("-- packages --");
        for (String pkg : new String[] { "java.net.URL", "java.net.Socket", "javax.net.ssl.HttpsURLConnection",
                "org.apache.http.client.HttpClient", "java.io.FileInputStream" }) {
            System.out.println("  " + pkg + " allowed=" + isValidPackage.invoke(manager, pkg));
        }

        System.out.println("-- classes --");
        for (String name : new String[] { "java.net.URL", "java.net.HttpURLConnection",
                "java.net.URLConnection", "javax.net.ssl.HttpsURLConnection", "java.net.Socket" }) {
            Class<?> type = Class.forName(name, false, HttpProbe.class.getClassLoader());
            System.out.println("  " + name + " allowed=" + isValidClass.invoke(manager, type));
        }

        System.out.println("-- methods (null means allowed) --");
        probeMethod(manager, isValidMethod, java.net.URL.class, "openConnection");
        probeMethod(manager, isValidMethod, java.net.URL.class, "openStream");
        probeMethod(manager, isValidMethod, java.net.URLConnection.class, "getInputStream");
        probeMethod(manager, isValidMethod, java.net.HttpURLConnection.class, "getResponseCode");
        probeMethod(manager, isValidMethod, java.net.Socket.class, "connect");

        System.out.println("-- groovy URL helpers --");
        probeGroovyHelper(manager, isValidMethod, "getText");
        probeGroovyHelper(manager, isValidMethod, "getBytes");

        System.out.println("-- control: system commands --");
        probeMethod(manager, isValidMethod, System.class, "exit");
        probeMethod(manager, isValidMethod, String.class, "execute");

        System.out.println("-- real HTTPS request from this runtime --");
        realRequest();
    }

    private static void probeMethod(Object manager, Method isValidMethod, Class<?> owner, String name) {
        for (Method method : owner.getMethods()) {
            if (!method.getName().equals(name)) continue;
            try {
                System.out.println("  " + owner.getSimpleName() + "." + name + " allowed="
                        + isValidMethod.invoke(manager, method));
            } catch (Throwable t) {
                Throwable cause = t.getCause() == null ? t : t.getCause();
                System.out.println("  " + owner.getSimpleName() + "." + name + " probe error: " + cause);
            }
            return;
        }
        System.out.println("  " + owner.getSimpleName() + "." + name + " not found");
    }

    private static void probeGroovyHelper(Object manager, Method isValidMethod, String name) {
        try {
            Class<?> helpers = Class.forName("org.codehaus.groovy.runtime.ResourceGroovyMethods");
            for (Method method : helpers.getMethods()) {
                if (!method.getName().equals(name)) continue;
                if (method.getParameterCount() != 1) continue;
                if (!method.getParameterTypes()[0].equals(java.net.URL.class)) continue;
                System.out.println("  ResourceGroovyMethods." + name + "(URL) allowed="
                        + isValidMethod.invoke(manager, method));
                return;
            }
            System.out.println("  ResourceGroovyMethods." + name + "(URL) not found");
        } catch (Throwable t) {
            System.out.println("  ResourceGroovyMethods probe error: " + t);
        }
    }

    private static void realRequest() {
        try {
            java.net.URL url = new java.net.URL("https://nexus.gtnewhorizons.com/repository/public/");
            java.net.HttpURLConnection connection = (java.net.HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(15000);
            connection.setRequestMethod("HEAD");
            int code = connection.getResponseCode();
            System.out.println("  HTTPS status=" + code);
            connection.disconnect();
        } catch (Throwable t) {
            System.out.println("  HTTPS failed: " + t);
        }
    }
}
