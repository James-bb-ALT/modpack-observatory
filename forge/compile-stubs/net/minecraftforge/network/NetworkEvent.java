// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forge-47.2.0-universal.jar:
//   NetworkEvent(Supplier<Context>), getPayload() -> FriendlyByteBuf,
//   getSource() -> Supplier<Context>, getLoginIndex();
//   Context.getDirection() / getPacketDispatcher() / attr() /
//   setPacketHandled() / getPacketHandled() / enqueueWork() /
//   getSender() / getNetworkManager() — note: getSender() and
//   getNetworkManager() DO exist in 47.2.0 (javap, 2026-12-09),
//   correcting the M6 README claim that they do not; the mod never
//   calls them. ServerCustomPayloadEvent / ClientCustomPayloadEvent /
//   login variants extend NetworkEvent; ChannelRegistrationChangeEvent
//   has getRegistrationChangeType(); RegistrationChangeType has ONLY
//   REGISTER / UNREGISTER. ICustomPacket has getInternalData() /
//   getName() / getIndex().
// FriendlyByteBuf/Connection/ServerPlayer/Attribute are stubbed
// minimally (netty is not on this VM; attr() is stubbed with Object).
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.network;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.eventbus.api.Event;

public class NetworkEvent extends Event {
    public NetworkEvent(Supplier<Context> source) {
    }

    public FriendlyByteBuf getPayload() {
        return null;
    }

    public Supplier<Context> getSource() {
        return null;
    }

    public int getLoginIndex() {
        return 0;
    }

    public static class Context {
        public NetworkDirection getDirection() {
            return NetworkDirection.PLAY_TO_SERVER;
        }

        public PacketDispatcher getPacketDispatcher() {
            return null;
        }

        public <T> Object attr(Object key) {
            return null;
        }

        public void setPacketHandled(boolean handled) {
        }

        public boolean getPacketHandled() {
            return false;
        }

        public CompletableFuture<Void> enqueueWork(Runnable runnable) {
            return CompletableFuture.completedFuture(null);
        }

        public ServerPlayer getSender() {
            return null;
        }

        public Connection getNetworkManager() {
            return null;
        }
    }

    public interface PacketDispatcher {
    }

    public static class ServerCustomPayloadEvent extends NetworkEvent {
        public ServerCustomPayloadEvent(ICustomPacket<?> packet, Supplier<Context> source) {
            super(source);
        }
    }

    public static class ClientCustomPayloadEvent extends NetworkEvent {
        public ClientCustomPayloadEvent(ICustomPacket<?> packet, Supplier<Context> source) {
            super(source);
        }
    }

    public static class ServerCustomPayloadLoginEvent extends ServerCustomPayloadEvent {
        public ServerCustomPayloadLoginEvent(ICustomPacket<?> packet, Supplier<Context> source) {
            super(packet, source);
        }
    }

    public static class ClientCustomPayloadLoginEvent extends ClientCustomPayloadEvent {
        public ClientCustomPayloadLoginEvent(ICustomPacket<?> packet, Supplier<Context> source) {
            super(packet, source);
        }
    }

    public static class ChannelRegistrationChangeEvent extends NetworkEvent {
        private final RegistrationChangeType type;

        public ChannelRegistrationChangeEvent(Supplier<Context> source, RegistrationChangeType type) {
            super(source);
            this.type = type;
        }

        public RegistrationChangeType getRegistrationChangeType() {
            return type;
        }
    }

    public enum RegistrationChangeType {
        REGISTER, UNREGISTER
    }
}
