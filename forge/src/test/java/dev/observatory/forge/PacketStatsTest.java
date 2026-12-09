package dev.observatory.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link PacketStats} — pure-Java M6 packet aggregation
 * (per-channel counts/bytes, per-second rates, login separation,
 * spam suspects). No payload is ever stored; only counts and bytes.
 */
public class PacketStatsTest {

    @Test
    void countsAndBytesAggregatePerChannelDirectionPhase() {
        PacketStats s = new PacketStats(60);
        s.notePacket("mymod:channel", "PLAY_TO_SERVER", 100, -1, 1_000L);
        s.notePacket("mymod:channel", "PLAY_TO_SERVER", 200, -1, 1_001L);
        s.notePacket("mymod:channel", "PLAY_TO_CLIENT", 50, -1, 1_001L);
        assertEquals(3, s.totalPackets());
        assertEquals(350, s.totalBytes());
        List<PacketStats.ChannelStats> snap = s.snapshot();
        assertEquals(2, snap.size());
        PacketStats.ChannelStats toServer = snap.stream()
                .filter(c -> c.key().direction().equals("PLAY_TO_SERVER")).findFirst().orElseThrow();
        assertEquals(2, toServer.count());
        assertEquals(300, toServer.bytesTotal());
        assertEquals(100, toServer.bytesMin());
        assertEquals(200, toServer.bytesMax());
        assertEquals(150.0, toServer.bytesMean(), 1e-9);
    }

    @Test
    void loginTrafficIsSeparatedFromPlay() {
        PacketStats s = new PacketStats(60);
        s.notePacket("unknown", "LOGIN_TO_SERVER", 40, -1, 1_000L);
        s.notePacket("unknown", "PLAY_TO_SERVER", 40, -1, 1_001L);
        assertEquals(1, s.loginPackets());
        assertEquals(40, s.loginBytes());
        assertEquals(2, s.totalPackets());
        assertEquals("login", s.snapshot().stream()
                .filter(c -> c.key().direction().equals("LOGIN_TO_SERVER"))
                .findFirst().orElseThrow().key().phase());
    }

    @Test
    void perSecondRateAveragesOverWindow() {
        PacketStats s = new PacketStats(10);
        for (int i = 0; i < 50; i++) {
            s.notePacket("mymod:fast", "PLAY_TO_SERVER", 10, -1, 1_000L + i);
        }
        PacketStats.Key key = new PacketStats.Key("mymod:fast", "PLAY_TO_SERVER", "play");
        assertEquals(5.0, s.packetsPerSecond(key), 1e-9);
        assertEquals(50.0, s.bytesPerSecond(key), 1e-9);
    }

    @Test
    void spamSuspectsOnlyFlagSustainedExcess() {
        PacketStats s = new PacketStats(10);
        for (int i = 0; i < 200; i++) {
            s.notePacket("spam:channel", "PLAY_TO_SERVER", 1, -1, 1_000L);
        }
        s.notePacket("quiet:channel", "PLAY_TO_SERVER", 1, -1, 1_000L);
        List<PacketStats.ChannelStats> suspects = s.spamSuspects(10);
        assertEquals(1, suspects.size());
        assertEquals("spam:channel", suspects.get(0).key().channel());
    }

    @Test
    void errorsCountWithoutPayload() {
        PacketStats s = new PacketStats(60);
        s.notePacket("mymod:channel", "PLAY_TO_SERVER", 10, -1, 1_000L);
        s.noteError("mymod:channel", "PLAY_TO_SERVER");
        assertEquals(1, s.snapshot().get(0).errors());
        assertEquals(1, s.totalPackets(), "an error is not a packet");
    }

    @Test
    void summaryAttributesCarryNoChannelContent() {
        PacketStats s = new PacketStats(60);
        s.notePacket("mymod:channel", "PLAY_TO_SERVER", 10, -1, 1_000L);
        assertEquals(1L, s.summaryAttributes().get("packets_total"));
        assertTrue(s.summaryAttributes().containsKey("channels_tracked"));
        assertTrue(s.summaryAttributes().toString().contains("mymod:channel"),
                "channel names (not payload) may appear in the top-channels list");
    }
}
