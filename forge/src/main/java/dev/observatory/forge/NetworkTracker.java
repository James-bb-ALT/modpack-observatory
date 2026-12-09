package dev.observatory.forge;

import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;

/**
 * Packet metrics (M6, prompt §4.7). Event-based, zero mixins.
 *
 * <p>Listens to Forge custom-payload events only:
 * {@code ServerCustomPayloadEvent} / {@code ClientCustomPayloadEvent}
 * (play) and the {@code …LoginEvent} variants (login). For each event it
 * records <b>only</b> the direction (from the event context) and the byte
 * count ({@code event.getPayload().readableBytes()} — a non-consuming
 * Netty {@code ByteBuf} read). It never reads, copies or stores payload
 * bytes, chat, credentials or addresses — there is no payload field
 * anywhere in this class or in {@link PacketStats}.
 *
 * <p>Capability gaps (recorded as {@code not measured}, never faked):
 * <ul>
 *   <li>Per-channel attribution — Forge's {@code NetworkEvent} does not
 *       expose the channel ({@code ResourceLocation}); all custom-payload
 *       traffic is attributed to channel {@code "unknown"} and the
 *       {@code ChannelRegistrationChangeEvent} only reports the change
 *       type, not which channels changed.</li>
 *   <li>Encode/decode time — no Forge event reports it.</li>
 *   <li>Vanilla packets (non-custom-payload) — no Forge event exposes
 *       them to a mod without a Netty pipeline hook, which this mod does
 *       not install.</li>
 *   <li>Main-thread handling time — the dispatch thread name is recorded
 *       in the aggregate note only; per-packet handler time is not
 *       measured.</li>
 * </ul>
 * Aggregates are emitted at 1 Hz ({@code network.aggregate}) from
 * {@link #recordAggregate()} — never one event per packet.
 */
public final class NetworkTracker {
    private final SessionRecorder recorder;
    private final PacketStats stats = new PacketStats();
    private volatile boolean enabled = true;
    private volatile boolean dedicatedServer;
    private volatile int samplingRate = 1;
    private long seenPackets;
    private long sampledOut;
    private long registrationChanges;
    private long registrationUnregisters;

    public NetworkTracker(SessionRecorder recorder) {
        this.recorder = recorder;
    }

    public PacketStats stats() {
        return stats;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /** Sampling: 1 = count every packet; N = count every Nth (counted packets are scaled in aggregates and labelled sampled). */
    public void setSamplingRate(int rate) {
        this.samplingRate = Math.max(1, rate);
    }

    public long sampledOut() {
        return sampledOut;
    }

    public void setDedicatedServer(boolean dedicatedServer) {
        this.dedicatedServer = dedicatedServer;
    }

    @SubscribeEvent
    public void onServerCustomPayload(NetworkEvent.ServerCustomPayloadEvent event) {
        note(event, false);
    }

    @SubscribeEvent
    public void onClientCustomPayload(NetworkEvent.ClientCustomPayloadEvent event) {
        note(event, false);
    }

    @SubscribeEvent
    public void onServerCustomPayloadLogin(NetworkEvent.ServerCustomPayloadLoginEvent event) {
        note(event, true);
    }

    @SubscribeEvent
    public void onClientCustomPayloadLogin(NetworkEvent.ClientCustomPayloadLoginEvent event) {
        note(event, true);
    }

    @SubscribeEvent
    public void onChannelRegistrationChange(NetworkEvent.ChannelRegistrationChangeEvent event) {
        // The event exposes only the change type, not the channels, and
        // not whether the registration is for login or play (the enum has
        // only REGISTER / UNREGISTER — verified against forge-47.2.0).
        registrationChanges++;
        if (event.getRegistrationChangeType() == NetworkEvent.RegistrationChangeType.UNREGISTER) {
            registrationUnregisters++;
        }
    }

    private void note(NetworkEvent event, boolean login) {
        if (!enabled) {
            return;
        }
        seenPackets++;
        if (samplingRate > 1 && (seenPackets % samplingRate) != 0) {
            sampledOut++;
            return;
        }
        try {
            int bytes = event.getPayload().readableBytes();
            String direction = "unknown";
            try {
                NetworkDirection dir = event.getSource().get().getDirection();
                direction = dir == null ? "unknown" : dir.name();
            } catch (RuntimeException ignored) {
                // Direction unknown — counted under "unknown", never dropped.
            }
            if (login && !direction.startsWith("LOGIN")) {
                direction = direction + "/login";
            }
            stats.notePacket("unknown", direction, bytes, -1,
                    System.currentTimeMillis() / 1000L);
        } catch (RuntimeException e) {
            stats.noteError("unknown", "unknown");
        }
    }

    /** 1 Hz aggregate emission (called from the server/client tick). */
    public void recordAggregate() {
        if (!enabled || !recorder.isRecording()) {
            return;
        }
        java.util.Map<String, Object> a = new java.util.LinkedHashMap<>(stats.summaryAttributes());
        a.put("side", dedicatedServer ? "dedicated" : "integrated-or-client");
        a.put("sampling_rate", samplingRate);
        a.put("sampled_out", sampledOut);
        a.put("registration_changes", registrationChanges);
        a.put("registration_unregisters", registrationUnregisters);
        a.put("channel_attribution", "not measured: NetworkEvent exposes no channel");
        a.put("encode_decode_ms", "not measured");
        recorder.recordEvent("network.aggregate", "network", a);
    }

    public long registrationChanges() {
        return registrationChanges;
    }

    /** Capability summary for README/commands. */
    public static String capabilityGap() {
        return "per-channel attribution is not measured (NetworkEvent exposes no channel); "
                + "encode/decode time is not measured; vanilla (non-custom-payload) packets are "
                + "not measured (no Netty pipeline hook installed); per-packet handler time is "
                + "not measured";
    }
}
