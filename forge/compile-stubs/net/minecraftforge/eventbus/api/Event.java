// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// It contains only the minimal API surface the Observatory mod sources
// reference. UNVERIFIED: the eventbus jar (net.minecraftforge:eventbus)
// is not present on this VM, so these signatures could not be checked
// with javap; they match the signatures the mod sources require.
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.eventbus.api;

public class Event {
    public enum Result {
        DENY, DEFAULT, ALLOW
    }

    private boolean canceled;
    private Result result = Result.DEFAULT;

    public boolean isCanceled() {
        return canceled;
    }

    public void setCanceled(boolean canceled) {
        this.canceled = canceled;
    }

    public boolean hasResult() {
        return true;
    }

    public Result getResult() {
        return result;
    }

    public void setResult(Result result) {
        this.result = result;
    }
}
