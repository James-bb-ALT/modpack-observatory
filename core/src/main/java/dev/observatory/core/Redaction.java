package dev.observatory.core;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Redaction of secrets and user-identifying paths from log lines (prompt §0.2).
 * Patterns: passwords/tokens/secrets/api keys, Bearer tokens, and home-directory
 * paths containing a username. Replacement is deterministic; the original
 * secret value never survives in the output.
 */
public final class Redaction {
    private Redaction() {}

    private static final Pattern SECRET_KV = Pattern.compile(
            "(?i)(password|passwd|pwd|token|secret|api[_-]?key|access[_-]?key|auth|credential)\\s*[:=]\\s*[^\\s,;\"']+");
    private static final Pattern BEARER = Pattern.compile("(?i)Bearer\\s+[A-Za-z0-9._\\-~+/=]+");
    private static final Pattern AUTHORIZATION = Pattern.compile("(?i)(Authorization:\\s*).*$");
    private static final Pattern UNIX_HOME = Pattern.compile("/home/[^/\\s]+");
    private static final Pattern WIN_HOME = Pattern.compile("(?i)C:\\\\Users\\\\[^\\\\\\s]+");
    private static final Pattern WIN_USERPROFILE = Pattern.compile("(?i)(C:\\\\Users\\\\)[^\\\\\\s]+");
    private static final Pattern SESSION_TOKEN = Pattern.compile("(?i)(session|oauth)[_-]?(token|id)\\s*[:=]\\s*[^\\s,;\"']+");

    public static String redact(String line) {
        if (line == null) return null;
        String out = line;
        out = SECRET_KV.matcher(out).replaceAll(m -> maskKv(m.group(0)));
        out = SESSION_TOKEN.matcher(out).replaceAll(m -> maskKv(m.group(0)));
        out = AUTHORIZATION.matcher(out).replaceAll("$1<REDACTED>");
        out = BEARER.matcher(out).replaceAll("Bearer <REDACTED>");
        out = UNIX_HOME.matcher(out).replaceAll("/home/<REDACTED>");
        out = WIN_USERPROFILE.matcher(out).replaceAll("$1<REDACTED>");
        return out;
    }

    /** Keeps the key name (useful for diagnosis) but masks the value. */
    private static String maskKv(String kv) {
        int sep = -1;
        for (int i = 0; i < kv.length(); i++) {
            char c = kv.charAt(i);
            if (c == '=' || c == ':') { sep = i; break; }
        }
        if (sep < 0) return "<REDACTED>";
        return kv.substring(0, sep + 1) + "<REDACTED>";
    }

    /** Returns true if the line still contains an obvious secret pattern (self-check for tests). */
    public static boolean containsSecret(String line) {
        if (line == null) return false;
        return SECRET_KV.matcher(line).find() && !line.contains("<REDACTED>")
                || BEARER.matcher(line).find() && !line.contains("Bearer <REDACTED>");
    }
}
