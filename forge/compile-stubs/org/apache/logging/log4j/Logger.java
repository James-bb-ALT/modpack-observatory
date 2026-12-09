// TEST-ONLY stub for offline compile-checks. This is NOT Log4j2.
// UNVERIFIED: no Log4j2 jar is on this VM; Logger's debug/info/warn/
// error/trace methods (with {} placeholders + varargs, and Throwable
// variants) are stubbed to the signatures the mod sources require.
// The real gate is ./gradlew :forge:build on Windows.
package org.apache.logging.log4j;

public class Logger {
    public void trace(String message, Object... params) {
    }

    public void debug(String message, Object... params) {
    }

    public void info(String message, Object... params) {
    }

    public void warn(String message, Object... params) {
    }

    public void error(String message, Object... params) {
    }

    public void warn(String message, Throwable t) {
    }

    public void error(String message, Throwable t) {
    }
}
