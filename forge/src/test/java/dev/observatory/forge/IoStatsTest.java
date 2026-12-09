package dev.observatory.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link IoStats} — pure-Java M6 I/O aggregation and
 * log-spam fingerprinting (normalisation, redaction, bounded storage).
 * No disk access, no Log4j classes involved.
 */
public class IoStatsTest {

    @Test
    void ioCountsAndDispatchMeanPerSubsystem() {
        IoStats s = new IoStats();
        s.noteIo("chunk", 2_000_000L, 0, null);
        s.noteIo("chunk", 4_000_000L, 1, null);
        s.noteIo("level", 1_000_000L, 0, null);
        List<IoStats.SubsystemStats> snap = s.snapshot();
        assertEquals(2, snap.size());
        IoStats.SubsystemStats chunk = snap.stream()
                .filter(x -> x.subsystem().equals("chunk")).findFirst().orElseThrow();
        assertEquals(2, chunk.ops());
        assertEquals(3.0, chunk.dispatchMeanMs(), 1e-9);
        assertEquals(1, chunk.errors());
        assertNull(chunk.bytesTotal(), "bytes are not measured for this subsystem");
    }

    @Test
    void repeatedLineCreatesFingerprintOnFifthRepeat() {
        IoStats s = new IoStats();
        String line = "Failed to load chunk 12, 34";
        for (int i = 0; i < IoStats.NORMALISE_AFTER - 1; i++) {
            assertNull(s.noteLogLine(line, 1000L + i), "no fingerprint before the threshold");
        }
        String fp = s.noteLogLine(line, 2000L);
        assertTrue(fp != null && fp.contains("#"),
                "5th repeat creates the normalised fingerprint: " + fp);
        assertNull(s.noteLogLine(line, 2001L), "later repeats update the count, not the return");
        List<IoStats.Fingerprint> top = s.topFingerprints(5);
        assertEquals(1, top.size());
        assertTrue(top.get(0).normalised().contains("#"),
                "numbers must be collapsed: " + top.get(0).normalised());
        assertEquals(6, top.get(0).count());
    }

    @Test
    void differentLinesAreCountedSeparately() {
        IoStats s = new IoStats();
        for (int i = 0; i < IoStats.NORMALISE_AFTER; i++) {
            s.noteLogLine("Failed to load chunk 12, 34", 1000L + i);
        }
        assertNull(s.noteLogLine("Failed to load chunk 56, 78", 2000L),
                "a different line has its own hash and its own count");
        assertEquals(1, s.topFingerprints(5).size());
    }

    @Test
    void normaliseCollapsesNumbersUuidsAndHex() {
        String nums = IoStats.normalise("player 12345 joined from 192.168.0.1");
        assertFalse(nums.contains("12345"), nums);
        assertFalse(nums.contains("192.168.0.1"), nums);
        assertTrue(nums.contains("#"), nums);
        String withUuid = IoStats.normalise("session 550e8400-e29b-41d4-a716-446655440000 ended");
        assertFalse(withUuid.contains("550e8400"), "UUIDs must be collapsed: " + withUuid);
        assertTrue(withUuid.contains("#UUID#"), withUuid);
        String withHex = IoStats.normalise("hash 0123456789abcdef0123456789abcdef seen");
        assertFalse(withHex.contains("0123456789abcdef"), "long hex must be collapsed: " + withHex);
        assertTrue(withHex.contains("#HEX#"), withHex);
    }

    @Test
    void normaliseRedactsSecrets() {
        String redacted = IoStats.normalise("login with password=hunter2 and token=abc123XYZ");
        assertFalse(redacted.contains("hunter2"), "passwords must be redacted: " + redacted);
        assertFalse(redacted.contains("abc123XYZ"), "tokens must be redacted: " + redacted);
        assertTrue(redacted.contains("password=<redacted>"), redacted);
        assertTrue(redacted.contains("token=<redacted>"), redacted);
    }

    @Test
    void fingerprintStoreIsBounded() {
        IoStats s = new IoStats();
        // Distinct lines must differ in LETTERS, not numbers: normalisation
        // collapses numbers, so "spam line 0" and "spam line 1" are the
        // same fingerprint by design.
        for (int i = 0; i < IoStats.MAX_FINGERPRINTS + 50; i++) {
            String line = "spam line " + letters(i);
            for (int j = 0; j < IoStats.NORMALISE_AFTER + 1; j++) {
                s.noteLogLine(line, 1000L + i);
            }
        }
        assertEquals(IoStats.MAX_FINGERPRINTS, s.topFingerprints(IoStats.MAX_FINGERPRINTS + 10).size());
        assertEquals(50, s.evictedFingerprints(), "oldest fingerprints must be evicted, not grow unbounded");
    }

    /** Base-26 letters-only encoding (no digits — digits would normalise away). */
    private static String letters(int n) {
        StringBuilder sb = new StringBuilder();
        do {
            sb.append((char) ('a' + (n % 26)));
            n /= 26;
        } while (n > 0);
        return sb.reverse().toString();
    }
}
