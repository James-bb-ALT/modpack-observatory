package dev.observatory.core;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Batched JSONL event writer. Callers never block indefinitely: {@link #write}
 * uses {@code offer} with a short timeout and counts drops when the bounded
 * queue is full. A single background thread drains in batches. {@link #close()}
 * flushes pending events and fsyncs (FileChannel.force) before returning.
 * Partial recovery: {@link Recovery} skips corrupt lines and counts them.
 */
public final class EventWriter implements AutoCloseable {
    public static final int DEFAULT_QUEUE_CAPACITY = 8192;
    public static final int DEFAULT_BATCH_SIZE = 256;

    private final Path path;
    private final BlockingQueue<String> queue;
    private final int batchSize;
    private final Thread writerThread;
    private final AtomicLong written = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();
    private volatile boolean closed;

    public EventWriter(Path path) throws IOException { this(path, DEFAULT_QUEUE_CAPACITY, DEFAULT_BATCH_SIZE); }

    public EventWriter(Path path, int queueCapacity, int batchSize) throws IOException {
        if (queueCapacity <= 0 || batchSize <= 0) throw new IllegalArgumentException("capacities must be > 0");
        this.path = path;
        this.queue = new ArrayBlockingQueue<>(queueCapacity);
        this.batchSize = batchSize;
        if (path.getParent() != null) Files.createDirectories(path.getParent());
        this.writerThread = new Thread(this::runLoop, "observatory-event-writer");
        this.writerThread.setDaemon(true);
        this.writerThread.start();
    }

    /** Non-blocking-ish write: waits at most 10 ms, then drops and counts. */
    public boolean write(Event event) {
        if (closed) { dropped.incrementAndGet(); return false; }
        String line = event.toJson();
        try {
            boolean ok = queue.offer(line, 10, TimeUnit.MILLISECONDS);
            if (!ok) dropped.incrementAndGet();
            return ok;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            dropped.incrementAndGet();
            return false;
        }
    }

    public long writtenCount() { return written.get(); }
    public long droppedCount() { return dropped.get(); }
    public int queuedCount() { return queue.size(); }
    public Path path() { return path; }

    private void runLoop() {
        try (BufferedWriter out = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
             java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(path,
                     StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
            List<String> batch = new ArrayList<>(batchSize);
            while (!closed || !queue.isEmpty()) {
                String first = queue.poll(50, TimeUnit.MILLISECONDS);
                if (first != null) {
                    batch.add(first);
                    queue.drainTo(batch, batchSize - 1);
                    for (String line : batch) {
                        out.write(line);
                        out.newLine();
                    }
                    written.addAndGet(batch.size());
                    batch.clear();
                    out.flush();
                }
            }
            out.flush();
            channel.force(true); // fsync on close path
        } catch (IOException | InterruptedException e) {
            // Writer failure must not crash the game: record as dropped and stop.
            dropped.addAndGet(queue.size());
            queue.clear();
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() throws IOException {
        closed = true;
        try { writerThread.join(10_000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        if (writerThread.isAlive()) {
            // Last resort: do not hang shutdown forever; pending events are lost but counted.
            dropped.addAndGet(queue.size());
        }
    }

    /** Partial-recovery reader: returns valid-looking lines, skips + counts corrupt ones. */
    public static final class Recovery {
        public final List<String> validLines = new ArrayList<>();
        public long corruptLines;
        public long totalLines;

        public static Recovery read(Path path) throws IOException {
            Recovery r = new Recovery();
            try (BufferedReader in = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                String line;
                while ((line = in.readLine()) != null) {
                    r.totalLines++;
                    if (line.isBlank()) { r.corruptLines++; continue; }
                    if (Event.looksLikeEventJson(line)) r.validLines.add(line);
                    else r.corruptLines++;
                }
            }
            return r;
        }
    }
}
