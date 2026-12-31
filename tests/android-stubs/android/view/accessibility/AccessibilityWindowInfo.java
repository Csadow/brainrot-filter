package android.view.accessibility;

public record AccessibilityWindowInfo(int getId, int getType, boolean isActive, boolean isFocused) {
    public static final int TYPE_APPLICATION = 1;
    public static final int TYPE_INPUT_METHOD = 2;
    public boolean isInPictureInPictureMode() { return false; }
    public int getLayer() { return 1; }
}
