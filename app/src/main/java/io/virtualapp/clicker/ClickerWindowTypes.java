package io.virtualapp.clicker;

/** WindowManager layout types and AccessibilityWindowInfo categories are different enums. */
final class ClickerWindowTypes {
    private ClickerWindowTypes() { }
    // LayoutParams and AccessibilityWindowInfo expose unrelated integer enums.
    static int accessibilityCategory(int layoutType) {
        if (layoutType == 2032) return 4; // TYPE_ACCESSIBILITY_OVERLAY in the two respective APIs.
        if (layoutType == 2038) return 3; // TYPE_APPLICATION_OVERLAY is reported as TYPE_SYSTEM.
        return -1;
    }
}
