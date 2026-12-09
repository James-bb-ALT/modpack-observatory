// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forge-47.2.0-universal.jar:
//   ICustomPacket<T> has getInternalData() -> FriendlyByteBuf,
//   getName() -> ResourceLocation, getIndex() -> int (plus default
//   getDirection()/getThis(), omitted). The real gate is
//   ./gradlew :forge:build on Windows.
package net.minecraftforge.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.ResourceLocation;

public interface ICustomPacket<T extends Packet<?>> {
    FriendlyByteBuf getInternalData();

    ResourceLocation getName();

    int getIndex();
}
