package android.content;
import android.database.ContentObserver;
import android.net.Uri;
public class ContentResolver {
    private ContentObserver observer;
    public void registerContentObserver(Uri uri, boolean descendants, ContentObserver observer) {
        this.observer = observer;
    }
    public void unregisterContentObserver(ContentObserver observer) {
        if (this.observer == observer) this.observer = null;
    }
    public void dispatchChange() { if (observer != null) observer.onChange(false); }
}
