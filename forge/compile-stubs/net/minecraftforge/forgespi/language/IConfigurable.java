// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forgespi-7.0.1.jar:
//   <T> Optional<T> getConfigElement(String...);
//   List<? extends IConfigurable> getConfigList(String...);
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.forgespi.language;

import java.util.List;
import java.util.Optional;

public interface IConfigurable {
    <T> Optional<T> getConfigElement(String... key);

    List<? extends IConfigurable> getConfigList(String... key);
}
