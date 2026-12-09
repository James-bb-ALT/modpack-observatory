package dev.observatory.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Simple JSON index file for sessions (one JSON object per line).
 * No SQLite: avoids native deps in the pure-Java core. Corrupt lines are
 * skipped and counted, mirroring EventWriter recovery semantics.
 */
public final class SessionIndex {
    private final Path indexPath;
    private final List<Session> sessions = new ArrayList<>();
    private long corruptLines;

    public SessionIndex(Path indexPath) { this.indexPath = indexPath; }

    public synchronized void add(Session s) { sessions.add(s); }

    public synchronized List<Session> sessions() { return Collections.unmodifiableList(new ArrayList<>(sessions)); }

    public synchronized Session findById(String sessionId) {
        for (Session s : sessions) if (s.sessionId().equals(sessionId)) return s;
        return null;
    }

    public long corruptLines() { return corruptLines; }
    public Path path() { return indexPath; }

    public synchronized void save() throws IOException {
        if (indexPath.getParent() != null) Files.createDirectories(indexPath.getParent());
        StringBuilder sb = new StringBuilder();
        for (Session s : sessions) sb.append(s.toJson()).append('\n');
        Files.writeString(indexPath, sb.toString(), StandardCharsets.UTF_8);
    }

    /** Loads the index; corrupt lines are skipped and counted. */
    public synchronized void load() throws IOException {
        sessions.clear();
        corruptLines = 0;
        if (!Files.exists(indexPath)) return;
        for (String line : Files.readAllLines(indexPath, StandardCharsets.UTF_8)) {
            if (line.isBlank()) { corruptLines++; continue; }
            try {
                sessions.add(Session.fromJson(line.trim()));
            } catch (RuntimeException e) {
                corruptLines++;
            }
        }
    }
}
