package android.view.accessibility;

import android.graphics.Rect;

public record AccessibilityNodeInfo(int getWindowId, CharSequence getPackageName,
                                    String getViewIdResourceName, AccessibilityNodeInfo... children) {
    public boolean isVisibleToUser() { return true; }
    public boolean refresh() { return true; }
    public void getBoundsInScreen(Rect bounds) { throw new AssertionError("Live scan read bounds"); }
    public int getChildCount() { return children.length; }
    public AccessibilityNodeInfo getChild(int index, int prefetch) { return children[index]; }
}
