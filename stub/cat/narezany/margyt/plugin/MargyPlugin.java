package cat.narezany.margyt.plugin;

import android.app.Activity;
import android.content.Context;
import java.util.List;

public class MargyPlugin {
    public static final int API = 4;

    protected final PluginContext margyt() { return null; }

    public void onStart(Context context) {}
    public void onActivityCreated(Activity activity) {}
    public void onActivityResumed(Activity activity) {}
    public void onActivityPaused(Activity activity) {}
    public int onColour(int colour) { return colour; }
    public String onRegion(String key, String value) { return value; }
    public void onStop() {}

    public void onScreen(Activity activity, String name) {}
    public List onFeed(List posts) { return posts; }
    public String onName(String uid, String name) { return name; }
    public CharSequence onText(CharSequence text) { return text; }

    public boolean onOpenSettings(Activity activity) { return false; }

    public void onAccountChanged(String uid) {}
    public void onSettingsChanged(String key) {}
}
