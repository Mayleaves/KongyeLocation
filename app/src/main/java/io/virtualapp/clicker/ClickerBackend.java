package io.virtualapp.clicker;

/** The user chooses one execution backend; unknown/old preferences preserve accessibility. */
public enum ClickerBackend {
    ACCESSIBILITY("accessibility"), SHIZUKU("shizuku");
    final String key;
    ClickerBackend(String key) { this.key = key; }
    static ClickerBackend from(String value) { return SHIZUKU.key.equals(value) ? SHIZUKU : ACCESSIBILITY; }
}
