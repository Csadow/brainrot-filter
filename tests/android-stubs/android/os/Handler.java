package android.os;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

public class Handler {
    private record Scheduled(Runnable task, long due) {}
    private static final List<Scheduled> scheduled = new ArrayList<>();
    private static final LinkedBlockingQueue<Runnable> posted = new LinkedBlockingQueue<>();
    public Handler(Looper main) {}
    public boolean post(Runnable task) { return posted.add(task); }
    public boolean postDelayed(Runnable task, long delay) {
        scheduled.add(new Scheduled(task, SystemClock.now + delay));
        return true;
    }
    public void removeCallbacks(Runnable task) { scheduled.removeIf(item -> item.task() == task); }
    public static boolean runNextBefore(long deadline) {
        Scheduled next = scheduled.stream().min(Comparator.comparingLong(Scheduled::due)).orElse(null);
        if (next == null || next.due() > deadline) return false;
        scheduled.remove(next);
        SystemClock.now = Math.max(SystemClock.now, next.due());
        next.task().run();
        return true;
    }
    public static Runnable takeWorkerResult() throws InterruptedException {
        Runnable callback = posted.poll(3, TimeUnit.SECONDS);
        if (callback == null) throw new AssertionError("Worker did not post a scan result");
        return callback;
    }

    public static void applyWorkerResult() throws InterruptedException { takeWorkerResult().run(); }
}
