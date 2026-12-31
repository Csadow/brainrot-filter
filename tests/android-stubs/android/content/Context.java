package android.content;

import android.app.KeyguardManager;
import android.os.PowerManager;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

public class Context {
    public static final int RECEIVER_NOT_EXPORTED = 4;
    public static final int MODE_PRIVATE = 0;
    private static final Map<String, Map<String, Object>> STORE = new HashMap<>();
    public String getPackageName() { return "io.github.csadow.brainrotfilter"; }
    private final ContentResolver resolver = new ContentResolver();
    private BroadcastReceiver receiver;
    public ContentResolver getContentResolver() { return resolver; }
    public void broadcast(String action) {
        if (receiver != null) receiver.onReceive(this, new Intent(action));
    }
    public SharedPreferences getSharedPreferences(String name, int mode) {
        Map<String, Object> values = STORE.computeIfAbsent(name, key -> new HashMap<>());
        return (SharedPreferences) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (instance, method, args) -> {
                    switch (method.getName()) {
                        case "getBoolean": case "getInt": case "getLong":
                            return values.getOrDefault(args[0], args[1]);
                        case "edit": return edit(values);
                        default: throw new AssertionError(method);
                    }
                });
    }
    private static SharedPreferences.Editor edit(Map<String, Object> values) {
        Map<String, Object> pending = new HashMap<>();
        return (SharedPreferences.Editor) Proxy.newProxyInstance(Context.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class}, (instance, method, args) -> {
                    switch (method.getName()) {
                        case "putBoolean": case "putInt": case "putLong":
                            pending.put((String) args[0], args[1]);
                            return instance;
                        case "remove":
                            pending.put((String) args[0], null);
                            return instance;
                        case "commit":
                            pending.forEach((k, v) -> { if (v == null) values.remove(k); else values.put(k, v); });
                            return true;
                        default: throw new AssertionError(method);
                    }
                });
    }
    public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter, int flags) {
        this.receiver = receiver;
        return null;
    }
    public void unregisterReceiver(BroadcastReceiver receiver) {
        if (this.receiver == receiver) this.receiver = null;
    }
    public <T> T getSystemService(Class<T> type) {
        if (type == PowerManager.class) return type.cast(new PowerManager());
        if (type == KeyguardManager.class) return type.cast(new KeyguardManager());
        throw new AssertionError(type);
    }
}
