package android.view.accessibility;

public record AccessibilityEvent(int getEventType, CharSequence getPackageName, int getWindowId,
                                 int getWindowChanges) {
    public static final int TYPE_WINDOW_STATE_CHANGED = 32;
    public static final int TYPE_WINDOW_CONTENT_CHANGED = 2048;
    public static final int TYPE_WINDOWS_CHANGED = 4194304;
    public static final int WINDOWS_CHANGE_ADDED = 1;
    public static final int WINDOWS_CHANGE_REMOVED = 2;
    public static final int WINDOWS_CHANGE_LAYER = 16;
    public static final int WINDOWS_CHANGE_ACTIVE = 32;
    public static final int WINDOWS_CHANGE_FOCUSED = 64;
    public static final int WINDOWS_CHANGE_PIP = 128;
}
