// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forge-47.2.0-universal.jar:
//   AddReloadListenerEvent(ReloadableServerResources, RegistryAccess),
//   getListeners() -> List<PreparableReloadListener>.
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.event;

import java.util.Collections;
import java.util.List;
import net.minecraft.core.RegistryAccess;
import net.minecraft.server.ReloadableServerResources;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraftforge.eventbus.api.Event;

public class AddReloadListenerEvent extends Event {
    public AddReloadListenerEvent(ReloadableServerResources resources, RegistryAccess registryAccess) {
    }

    public void addListener(PreparableReloadListener listener) {
    }

    public List<PreparableReloadListener> getListeners() {
        return Collections.emptyList();
    }
}
