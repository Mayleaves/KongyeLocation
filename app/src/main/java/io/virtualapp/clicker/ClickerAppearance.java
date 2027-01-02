package io.virtualapp.clicker;

import java.util.Objects;

/** Independent visual preferences; never part of a click plan or input authority. */
final class ClickerAppearance {
    enum Surface {
        FOLLOW("follow"), LIGHT("light"), DARK("dark");
        final String key;
        Surface(String key) { this.key = key; }
        static Surface from(String key) {
            for (Surface value : values()) if (value.key.equals(key)) return value;
            return FOLLOW;
        }
    }

    enum Accent {
        ROSE("rose", 0xFFDF6E5B, 0xFFF4A386),
        BLUE("blue", 0xFF3568BE, 0xFF8DB9FF),
        MINT("mint", 0xFF237C68, 0xFF79D9BB),
        VIOLET("violet", 0xFF7659AF, 0xFFC8AEFF);
        final String key;
        final int color;
        final int darkMarker;
        Accent(String key, int color, int darkMarker) {
            this.key = key;
            this.color = color;
            this.darkMarker = darkMarker;
        }
        static Accent from(String key) {
            for (Accent value : values()) if (value.key.equals(key)) return value;
            return ROSE;
        }
    }

    static final class Palette {
        final boolean dark;
        final int surface;
        final int chip;
        final int ink;
        final int secondary;
        final int grip;
        final int line;
        final int warning;
        final int accent;
        final int marker;
        final int softAccent;
        final int primaryInk = 0xFFFAF4EC;

        Palette(boolean dark, Accent choice) {
            this.dark = dark;
            surface = dark ? 0xFF202430 : 0xFFFCFCFE;
            chip = dark ? 0xFF282C3B : 0xFFECEEF4;
            ink = dark ? 0xFFF5EFE8 : 0xFF181A20;
            secondary = dark ? 0xFFA09AA8 : 0xFF6B7080;
            grip = dark ? 0xFF676475 : 0xFF9CA2B2;
            line = dark ? 0xFF2D3142 : 0xFFE5E8F0;
            warning = dark ? 0xFFFFB4AB : 0xFFB3261E;
            accent = choice.color;
            // Preserve the existing warm point ring for the default appearance.
            marker = choice == Accent.ROSE || !dark ? choice.color : choice.darkMarker;
            softAccent = choice == Accent.ROSE ? (dark ? 0xFF332328 : 0xFFFFEFEA)
                    : blend(chip, accent, dark ? 0.20f : 0.12f);
        }
    }

    final Surface surface;
    final Accent accent;

    ClickerAppearance(Surface surface, Accent accent) {
        if (surface == null || accent == null) throw new IllegalArgumentException("Missing clicker appearance");
        this.surface = surface;
        this.accent = accent;
    }

    static ClickerAppearance defaults() { return new ClickerAppearance(Surface.FOLLOW, Accent.ROSE); }
    static ClickerAppearance from(String surface, String accent) {
        return new ClickerAppearance(Surface.from(surface), Accent.from(accent));
    }
    ClickerAppearance withSurface(Surface value) { return new ClickerAppearance(value, accent); }
    ClickerAppearance withAccent(Accent value) { return new ClickerAppearance(surface, value); }
    Palette palette(boolean appDark) {
        return new Palette(surface == Surface.DARK || (surface == Surface.FOLLOW && appDark), accent);
    }

    private static int blend(int from, int to, float fraction) {
        int red = Math.round((from >> 16 & 255) + ((to >> 16 & 255) - (from >> 16 & 255)) * fraction);
        int green = Math.round((from >> 8 & 255) + ((to >> 8 & 255) - (from >> 8 & 255)) * fraction);
        int blue = Math.round((from & 255) + ((to & 255) - (from & 255)) * fraction);
        return 0xFF000000 | red << 16 | green << 8 | blue;
    }

    @Override public boolean equals(Object other) {
        return other instanceof ClickerAppearance && surface == ((ClickerAppearance) other).surface
                && accent == ((ClickerAppearance) other).accent;
    }
    @Override public int hashCode() { return Objects.hash(surface, accent); }
}
