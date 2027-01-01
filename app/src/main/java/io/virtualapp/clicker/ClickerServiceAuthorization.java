package io.virtualapp.clicker;

/** Read-only saved consent, independent of whether the system has bound the service yet. */
final class ClickerServiceAuthorization {
    private ClickerServiceAuthorization() { }

    static boolean isGranted(boolean accessibilityEnabled, String enabledServices,
                             String hostPackage, String serviceClass) {
        if (!accessibilityEnabled || enabledServices == null || hostPackage == null || serviceClass == null) return false;
        for (String component : enabledServices.split(":")) {
            int slash = component.indexOf('/');
            if (slash <= 0 || slash == component.length() - 1) continue;
            if (!hostPackage.equals(component.substring(0, slash))) continue;
            String name = component.substring(slash + 1);
            if (name.startsWith(".")) name = hostPackage + name;
            if (serviceClass.equals(name)) return true;
        }
        return false;
    }
}
