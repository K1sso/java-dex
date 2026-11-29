package cat.narezany.margyt.plugin;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;

public interface PluginContext {
    interface Downloaded {
        void onDownloaded(File file, boolean success);
    }

    Context context();
    String id();
    File folder();
    SharedPreferences prefs();
    void log(String message);

    void addSettingsRow(String title, String subtitle, Runnable action);
    void showWindow(String title, String message);
    void offer(String label, Runnable action);
    void progress(String what, int percent);
    void progressGone();
    Activity screen();

    String accountId();
    SharedPreferences accountPrefs();
    int accentColour();
    Activity activity();
    void onUiThread(Runnable action);
    void copyText(String text);
    void download(String url, String name, Downloaded callback);
}
