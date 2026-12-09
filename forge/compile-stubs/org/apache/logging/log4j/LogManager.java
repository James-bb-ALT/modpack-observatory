// TEST-ONLY stub for offline compile-checks. This is NOT Log4j2.
// UNVERIFIED: no Log4j2 jar is on this VM (see Logger.java).
// The real gate is ./gradlew :forge:build on Windows.
package org.apache.logging.log4j;

public class LogManager {
    public static Logger getLogger() {
        return new Logger();
    }

    public static Logger getLogger(Class<?> clazz) {
        return new Logger();
    }

    public static Logger getLogger(String name) {
        return new Logger();
    }
}
