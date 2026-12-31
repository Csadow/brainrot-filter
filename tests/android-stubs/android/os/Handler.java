package android.os;

public class Handler {
    public Handler(Looper main) {}
    public boolean post(Runnable task) { throw new AssertionError(); }
    public boolean postDelayed(Runnable task, long delay) { return true; }
    public void removeCallbacks(Runnable task) {}
}
