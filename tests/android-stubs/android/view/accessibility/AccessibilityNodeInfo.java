package android.view.accessibility;

import android.graphics.Rect;

import java.util.function.BooleanSupplier;

public record AccessibilityNodeInfo(int getWindowId, CharSequence getPackageName,
                                    String getViewIdResourceName, int sourceId,
                                    BooleanSupplier canRefresh, AccessibilityNodeInfo... children) {
    private static int nextSourceId;
    public AccessibilityNodeInfo(int window, CharSequence owner, String id,
                                 AccessibilityNodeInfo... children) {
        this(window, owner, id, ++nextSourceId, () -> true, children);
    }
    // Distinct Java snapshots of the same Android source must compare alike.
    @Override public boolean equals(Object other) {
        return other instanceof AccessibilityNodeInfo node && sourceId == node.sourceId
                && getWindowId == node.getWindowId;
    }
    @Override public int hashCode() { return 31 * sourceId + getWindowId; }
    public boolean isVisibleToUser() { return true; }
    public boolean refresh() { return canRefresh.getAsBoolean(); }
    public void getBoundsInScreen(Rect bounds) { throw new AssertionError("Live scan read bounds"); }
    public String getViewIdResourceName() {
        if ("example.other".contentEquals(getPackageName)) throw new AssertionError("Non-target resource ID read");
        return getViewIdResourceName;
    }
    public int getChildCount() {
        if ("example.other".contentEquals(getPackageName)) throw new AssertionError("Non-target traversal");
        return children.length;
    }
    public AccessibilityNodeInfo getChild(int index, int prefetch) { return children[index]; }
}
