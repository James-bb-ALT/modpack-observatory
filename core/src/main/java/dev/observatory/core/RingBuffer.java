package dev.observatory.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Bounded, preallocated ring buffer.
 * Single lock (synchronized, minimal critical section) — safe for multiple
 * producers and multiple consumers. When full, the oldest entry is overwritten
 * (wrap semantics) and the drop is counted per event type via {@code typeFn}.
 * Drops are never silent: {@link #droppedByType()} reports them.
 */
public final class RingBuffer<T> {
    private final Object[] buf;
    private final int capacity;
    private final Function<T, String> typeFn;
    private int head; // oldest
    private int tail; // next write
    private int size;
    private long totalOffered;
    private long totalDropped;
    private final Map<String, Long> droppedByType = new HashMap<>();

    public RingBuffer(int capacity, Function<T, String> typeFn) {
        if (capacity <= 0) throw new IllegalArgumentException("capacity must be > 0");
        this.capacity = capacity;
        this.buf = new Object[capacity];
        this.typeFn = typeFn == null ? t -> "unknown" : typeFn;
    }

    public RingBuffer(int capacity) { this(capacity, null); }

    /** Offers an item; overwrites the oldest when full (counts a drop). Never blocks. */
    public synchronized boolean offer(T item) {
        if (item == null) throw new IllegalArgumentException("item must not be null");
        totalOffered++;
        if (size == capacity) {
            @SuppressWarnings("unchecked") T dropped = (T) buf[head];
            String type = typeFn.apply(dropped);
            droppedByType.merge(type, 1L, Long::sum);
            totalDropped++;
            buf[head] = null;
            head = (head + 1) % capacity;
            size--;
        }
        buf[tail] = item;
        tail = (tail + 1) % capacity;
        size++;
        return true;
    }

    public synchronized T poll() {
        if (size == 0) return null;
        @SuppressWarnings("unchecked") T item = (T) buf[head];
        buf[head] = null;
        head = (head + 1) % capacity;
        size--;
        return item;
    }

    /** Drains up to {@code max} items in FIFO order. */
    public synchronized List<T> drain(int max) {
        List<T> out = new ArrayList<>(Math.min(max, size));
        while (out.size() < max && size > 0) out.add(poll());
        return out;
    }

    public synchronized List<T> drainAll() { return drain(size); }
    public synchronized int size() { return size; }
    public int capacity() { return capacity; }
    public synchronized boolean isEmpty() { return size == 0; }
    public synchronized boolean isFull() { return size == capacity; }
    public synchronized long totalOffered() { return totalOffered; }
    public synchronized long totalDropped() { return totalDropped; }
    public synchronized Map<String, Long> droppedByType() { return new HashMap<>(droppedByType); }
}
