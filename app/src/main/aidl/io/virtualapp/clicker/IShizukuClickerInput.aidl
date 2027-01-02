package io.virtualapp.clicker;

/** Fixed window metadata / input operations only; permission is granted in Shizuku Manager. */
interface IShizukuClickerInput {
    String snapshot(String ownWindowPrefix) = 0;
    boolean tap(String expectedComponent, String expectedToken, int x, int y, int pressMs, String ownWindowPrefix) = 1;
    int inputCapabilities() = 2;
    boolean metadataDirect() = 3;
    boolean tapProfile(String expectedComponent, String expectedToken, int x, int y, int pressMs,
        String ownWindowPrefix, in float[] pointCoordinates, in int[] radii, in float[] safeAndControls) = 4;
    // Shizuku's reserved destroy transaction is FIRST_CALL_TRANSACTION + 16777114.
    void destroy() = 16777114;
}
