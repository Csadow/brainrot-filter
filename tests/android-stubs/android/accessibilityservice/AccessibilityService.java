package android.accessibilityservice;

import android.content.Context;
import android.content.Intent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.List;

// Models the framework resetting dynamic info to the XML defaults on a new binding.
public abstract class AccessibilityService extends Context {
    public static final int GLOBAL_ACTION_BACK = 1;
    public static boolean acceptDynamicInfo = true;
    public static AccessibilityNodeInfo root;
    public static List<AccessibilityWindowInfo> windows = List.of();
    public static int backCalls;
    public static boolean acceptBack = true;
    private int events = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
    private int flags = AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
    public AccessibilityServiceInfo getServiceInfo() {
        AccessibilityServiceInfo info = new AccessibilityServiceInfo();
        info.eventTypes = events;
        info.flags = flags;
        return info;
    }
    public void setServiceInfo(AccessibilityServiceInfo info) {
        if (acceptDynamicInfo) {
            events = info.eventTypes;
            flags = info.flags;
        }
    }
    protected void onServiceConnected() {}
    public boolean onUnbind(Intent intent) { return false; }
    public void onDestroy() {}
    public abstract void onAccessibilityEvent(AccessibilityEvent event);
    public abstract void onInterrupt();
    public static int rootReads;
    public static int windowReads;
    public AccessibilityNodeInfo getRootInActiveWindow(int prefetch) {
        if (prefetch != 0) throw new AssertionError("Unexpected prefetch");
        rootReads++;
        return root;
    }
    public List<AccessibilityWindowInfo> getWindows() { windowReads++; return windows; }
    public boolean clearCache() { return true; }
    public boolean performGlobalAction(int action) {
        if (action != GLOBAL_ACTION_BACK) throw new AssertionError(action);
        backCalls++;
        return acceptBack;
    }
}
