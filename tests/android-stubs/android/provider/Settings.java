package android.provider;

import android.content.ContentResolver;

public final class Settings {
    public static final class Secure {
        public static final String ENABLED_ACCESSIBILITY_SERVICES = "enabled_accessibility_services";
        public static String enabledServices = "io.github.csadow.brainrotfilter/.ProbeService";
        public static android.net.Uri getUriFor(String key) { return null; }
        public static String getString(ContentResolver resolver, String key) {
            if (!ENABLED_ACCESSIBILITY_SERVICES.equals(key)) throw new AssertionError(key);
            return enabledServices;
        }
    }
    public static final class Global {
        public static final String BOOT_COUNT = "boot_count";
        public static int bootCount = 1;
        public static int getInt(ContentResolver resolver, String key, int defaultValue) {
            if (!BOOT_COUNT.equals(key)) throw new AssertionError(key);
            return bootCount;
        }
    }
}
