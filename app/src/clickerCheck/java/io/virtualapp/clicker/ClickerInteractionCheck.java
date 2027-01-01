package io.virtualapp.clicker;

/** Code-only regression for entry dragging, full touch bounds, transient gaps and backend defaults. */
public final class ClickerInteractionCheck {
    private static int assertions;
    public static void main(String[] args) {
        ClickerPointerGesture pointer = new ClickerPointerGesture();
        pointer.down(10, 20);
        check(!pointer.move(12, 22, 8), "Small jitter unexpectedly dragged");
        check(pointer.finish(false), "Unmoved UP did not tap");
        pointer.down(10, 20);
        check(pointer.move(40, 20, 8), "Ordinary movement cancelled drag instead of starting it");
        check(pointer.dragging(), "Direct drag lost pointer ownership");
        check(!pointer.longPress(), "Long press restarted a direct drag");
        check(!pointer.finish(false), "Drag was also delivered as a tap");
        pointer.down(10, 20);
        check(pointer.longPress() && pointer.dragging(), "Long press did not enable bottom-close dragging");
        check(!pointer.finish(true) && !pointer.dragging(), "Cancel kept drag or clicked");
        pointer.down(10, 20);
        check(!pointer.finish(true), "Cancelled tap clicked");
        check(!pointer.longPress(), "Late long-press callback resurrected a released pointer");
        ClickerGeometry.Bounds safe = new ClickerGeometry.Bounds(0, 24, 1080, 2320);
        for (boolean right : new boolean[]{false, true}) {
            int x = ClickerDock.edgeX(right, 48, safe);
            check(safe.covers(new ClickerGeometry.Bounds(x, 100, x + 48, 148)), "Entry touch window is clipped/offscreen");
            int glyphTranslation = right ? 24 : -24;
            ClickerGeometry.Bounds glyph = new ClickerGeometry.Bounds(x + glyphTranslation, 100, x + glyphTranslation + 48, 148).intersect(new ClickerGeometry.Bounds(x, 100, x + 48, 148));
            check(glyph.right - glyph.left == 24, "Docked glyph is not visually half visible");
        }
        ClickerWindowRecovery recovery = new ClickerWindowRecovery();
        check(!recovery.keepPaused(true, true, 100), "A never-displayed target retained an overlay");
        recovery.displayed();
        check(recovery.keepPaused(true, true, 100), "Transient replacement instantly hid controls");
        check(recovery.keepPaused(true, true, 1500), "Short metadata gap was not tolerated");
        check(!recovery.keepPaused(true, true, 1600), "Repeated gaps extended grace forever");
        check(!recovery.keepPaused(false, true, 101), "Foreign app/lockscreen uncertainty retained controls");
        recovery.displayed();
        check(recovery.keepPaused(true, true, 3000), "Verified recovery did not reset grace");
        recovery.clear();
        check(!recovery.keepPaused(true, true, 3001), "Closed session recovered without a new launch");
        check(ClickerBackend.from(null) == ClickerBackend.ACCESSIBILITY, "Fresh install enabled Shizuku implicitly");
        check(ClickerBackend.from("unknown") == ClickerBackend.ACCESSIBILITY, "Unknown backend changed old installations");
        check(ClickerBackend.from("shizuku") == ClickerBackend.SHIZUKU, "Explicit Shizuku preference was lost");
        System.out.println("ClickerInteractionCheck: " + assertions + " assertions passed; code only");
    }
    private static void check(boolean condition, String message) { assertions++; if (!condition) throw new AssertionError(message); }
}
