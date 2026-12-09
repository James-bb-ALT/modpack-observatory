package dev.observatory.core;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Session metadata. SQLite is deliberately NOT used (stdlib only, no native
 * deps — prompt §3.3 allows a simple JSON index; see {@link SessionIndex}).
 */
public record Session(
        String sessionId,
        String label,
        long processId,
        String processRole,
        long startedWallMillis,
        Long endedWallMillis,
        String minecraftVersion,
        String loader,
        String profile,
        long eventCount,
        long droppedEvents,
        String tracePath) {

    public Session {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(label, "label");
        if (processId <= 0) throw new IllegalArgumentException("processId must be > 0");
        if (eventCount < 0 || droppedEvents < 0) throw new IllegalArgumentException("counts must be >= 0");
    }

    public static Session start(String label, long processId, String processRole,
                                String minecraftVersion, String loader, String profile, String tracePath) {
        return new Session(UUID.randomUUID().toString(), label, processId, processRole,
                Instant.now().toEpochMilli(), null, minecraftVersion, loader, profile, 0, 0, tracePath);
    }

    public Session end(long eventCount, long droppedEvents) {
        return new Session(sessionId, label, processId, processRole, startedWallMillis,
                Instant.now().toEpochMilli(), minecraftVersion, loader, profile,
                eventCount, droppedEvents, tracePath);
    }

    public boolean isOpen() { return endedWallMillis == null; }

    String toJson() {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"session_id\":\"").append(Event.escape(sessionId)).append('"');
        sb.append(",\"label\":\"").append(Event.escape(label)).append('"');
        sb.append(",\"process_id\":").append(processId);
        sb.append(",\"process_role\":\"").append(Event.escape(processRole)).append('"');
        sb.append(",\"started_wall_millis\":").append(startedWallMillis);
        sb.append(",\"ended_wall_millis\":").append(endedWallMillis == null ? "null" : endedWallMillis);
        sb.append(",\"minecraft_version\":").append(mc(minecraftVersion));
        sb.append(",\"loader\":").append(mc(loader));
        sb.append(",\"profile\":\"").append(Event.escape(profile)).append('"');
        sb.append(",\"event_count\":").append(eventCount);
        sb.append(",\"dropped_events\":").append(droppedEvents);
        sb.append(",\"trace_path\":").append(mc(tracePath));
        sb.append('}');
        return sb.toString();
    }

    private static String mc(String v) { return v == null ? "null" : "\"" + Event.escape(v) + "\""; }

    static Session fromJson(String json) {
        // Minimal field extraction for our own written format (no full JSON parser in stdlib).
        String id = extractString(json, "session_id");
        String label = extractString(json, "label");
        long pid = extractLong(json, "process_id");
        String role = extractString(json, "process_role");
        long started = extractLong(json, "started_wall_millis");
        Long ended = extractNullableLong(json, "ended_wall_millis");
        String mcVersion = extractNullableString(json, "minecraft_version");
        String loader = extractNullableString(json, "loader");
        String profile = extractString(json, "profile");
        long events = extractLong(json, "event_count");
        long dropped = extractLong(json, "dropped_events");
        String trace = extractNullableString(json, "trace_path");
        return new Session(id, label, pid, role, started, ended, mcVersion, loader, profile, events, dropped, trace);
    }

    static String extractString(String json, String key) {
        String v = extractNullableString(json, key);
        if (v == null) throw new IllegalArgumentException("missing key " + key + " in " + json);
        return v;
    }

    static String extractNullableString(String json, String key) {
        String pat = "\"" + key + "\":";
        int i = json.indexOf(pat);
        if (i < 0) return null;
        int s = i + pat.length();
        if (json.startsWith("null", s)) return null;
        if (json.charAt(s) != '"') return null;
        int e = json.indexOf('"', s + 1);
        return json.substring(s + 1, e);
    }

    static long extractLong(String json, String key) {
        String pat = "\"" + key + "\":";
        int i = json.indexOf(pat);
        if (i < 0) throw new IllegalArgumentException("missing key " + key);
        int s = i + pat.length();
        int e = s;
        while (e < json.length() && (Character.isDigit(json.charAt(e)) || json.charAt(e) == '-')) e++;
        return Long.parseLong(json.substring(s, e));
    }

    static Long extractNullableLong(String json, String key) {
        String pat = "\"" + key + "\":";
        int i = json.indexOf(pat);
        if (i < 0) return null;
        int s = i + pat.length();
        if (json.startsWith("null", s)) return null;
        int e = s;
        while (e < json.length() && (Character.isDigit(json.charAt(e)) || json.charAt(e) == '-')) e++;
        return Long.parseLong(json.substring(s, e));
    }
}
