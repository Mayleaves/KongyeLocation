package io.virtualapp.clicker;

/** Standalone appearance checks: no Android, permissions, target windows or input. */
public final class ClickerAppearanceCheck {
    private static int assertions;

    public static void main(String[] args) {
        ClickerAppearance defaults = ClickerAppearance.defaults();
        check(defaults.surface == ClickerAppearance.Surface.FOLLOW && defaults.accent == ClickerAppearance.Accent.ROSE,
                "Fresh appearance did not preserve the existing style");
        check(defaults.equals(ClickerAppearance.from(null, null)), "Unset visual preferences changed the default");
        check(defaults.equals(ClickerAppearance.from("unknown", "unknown")), "Unknown visual preferences did not fall back safely");
        check(defaults.hashCode() == ClickerAppearance.from("follow", "rose").hashCode(), "Appearance equality/hash mismatch");
        check(defaults.palette(true).surface == 0xFF202430 && defaults.palette(false).surface == 0xFFFCFCFE,
                "Follow mode changed the old sheet surfaces");
        check(defaults.palette(true).accent == 0xFFDF6E5B && defaults.palette(false).accent == 0xFFDF6E5B,
                "Default warm accent was changed");
        for (ClickerAppearance.Surface surface : ClickerAppearance.Surface.values()) {
            for (ClickerAppearance.Accent accent : ClickerAppearance.Accent.values()) {
                ClickerAppearance appearance = new ClickerAppearance(surface, accent);
                check(appearance.equals(ClickerAppearance.from(surface.key, accent.key)), "Appearance keys did not round-trip");
                for (boolean hostDark : new boolean[]{false, true}) {
                    ClickerAppearance.Palette palette = appearance.palette(hostDark);
                    boolean expectedDark = surface == ClickerAppearance.Surface.DARK
                            || (surface == ClickerAppearance.Surface.FOLLOW && hostDark);
                    check(palette.dark == expectedDark, "Explicit surface inherited the wrong host theme");
                    for (int color : new int[]{palette.surface, palette.chip, palette.ink, palette.secondary,
                            palette.grip, palette.line, palette.warning, palette.accent, palette.marker, palette.softAccent}) {
                        check(color >>> 24 == 255, "A visual preset unexpectedly made controls transparent");
                    }
                }
            }
        }
        try { new ClickerAppearance(null, ClickerAppearance.Accent.ROSE); throw new AssertionError("Null surface accepted"); }
        catch (IllegalArgumentException expected) { assertions++; }
        try { new ClickerAppearance(ClickerAppearance.Surface.FOLLOW, null); throw new AssertionError("Null accent accepted"); }
        catch (IllegalArgumentException expected) { assertions++; }
        System.out.println("ClickerAppearanceCheck: " + assertions + " assertions passed");
    }

    private static void check(boolean condition, String message) {
        assertions++;
        if (!condition) throw new AssertionError(message);
    }
}
