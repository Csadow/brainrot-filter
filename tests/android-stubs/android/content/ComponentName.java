package android.content;

public final class ComponentName {
    private final String name;
    public ComponentName(Context context, Class<?> type) { this(context.getPackageName() + "/" + type.getName()); }
    private ComponentName(String name) { this.name = name; }
    public static ComponentName unflattenFromString(String value) {
        int slash = value.indexOf('/');
        if (slash < 1 || slash == value.length() - 1) return null;
        String pkg = value.substring(0, slash);
        String cls = value.substring(slash + 1);
        return new ComponentName(pkg + "/" + (cls.startsWith(".") ? pkg + cls : cls));
    }
    @Override public boolean equals(Object other) {
        return other instanceof ComponentName && name.equals(((ComponentName) other).name);
    }
    @Override public int hashCode() { return name.hashCode(); }
}
