package margyt.fakestreak;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AbsListView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.WeakHashMap;

import cat.narezany.margyt.plugin.MargyPlugin;

public final class FakeStreak extends MargyPlugin {

    private static final String KEY = "fake.days.";
    private static final String LEARN = "fake.learn.";
    private static final Object INJECT_TAG = new Object();

    // Fallback-шкала (приближение). Правится здесь; выученные цвета имеют приоритет.
    private static final int[][] TIERS = {
            {1,    0xFF9E9E9E},
            {3,    0xFFFFB300},
            {10,   0xFFFF7A1A},
            {30,   0xFFFF3B30},
            {100,  0xFFA855F7},
            {300,  0xFF3B82F6},
            {1000, 0xFF10B981},
    };

    private final Handler main = new Handler(Looper.getMainLooper());
    private final TreeMap<Integer, Integer> learned = new TreeMap<>();
    private final HashMap<String, String> displayNames = new HashMap<>();

    private final WeakHashMap<TextView, CharSequence> origText = new WeakHashMap<>();
    private final WeakHashMap<TextView, String> appliedText = new WeakHashMap<>();
    private final WeakHashMap<TextView, ColorStateList> origTextColors = new WeakHashMap<>();
    private final WeakHashMap<ImageView, ColorFilter> origFilter = new WeakHashMap<>();
    private final WeakHashMap<ImageView, ColorFilter> appliedFilter = new WeakHashMap<>();
    private final WeakHashMap<TextView, ColorStateList> origTint = new WeakHashMap<>();
    private final WeakHashMap<TextView, Boolean> appliedTint = new WeakHashMap<>();
    private final WeakHashMap<TextView, CharSequence> origName = new WeakHashMap<>();
    private final WeakHashMap<TextView, String> appliedName = new WeakHashMap<>();
    private final WeakHashMap<View, Hook> hooks = new WeakHashMap<>();
    private final WeakHashMap<View, View.OnTouchListener> prevTouch = new WeakHashMap<>();

    private View observedDecor;
    private ViewTreeObserver.OnGlobalLayoutListener layoutListener;
    private ViewTreeObserver.OnScrollChangedListener scrollListener;
    private long lastWalk;
    private boolean walkPending;
    private String previewKey;
    private int previewValue;

    // ---------- lifecycle ----------

    @Override public void onStart(Context context) {
        loadLearned();
        margyt().addSettingsRow("Фейковый огонек",
                "Зажми чат в списке → настройка дней. Значение своё у каждого чата.",
                () -> margyt().showWindow("Фейковый огонек",
                        "Всё локально. Сброс возвращает настоящее состояние TikTok."));
        Activity a = margyt().activity();
        if (a != null) watch(a);
    }

    @Override public void onActivityResumed(Activity activity) { watch(activity); }
    @Override public void onScreen(Activity activity, String name) { watch(activity); }
    @Override public void onAccountChanged(String uid) { previewKey = null; apply(); }

    @Override public void onStop() {
        margyt().onUiThread(() -> {
            try {
                unwatch();
                restoreAll();
            } catch (Throwable t) { log("stop: " + t); }
        });
    }

    private void watch(final Activity activity) {
        margyt().onUiThread(() -> {
            try {
                View decor = activity.getWindow().getDecorView();
                if (decor == observedDecor) { apply(); return; }
                unwatch();
                observedDecor = decor;
                layoutListener = () -> apply();
                scrollListener = () -> apply();
                decor.getViewTreeObserver().addOnGlobalLayoutListener(layoutListener);
                decor.getViewTreeObserver().addOnScrollChangedListener(scrollListener);
                apply();
            } catch (Throwable t) { log("watch: " + t); }
        });
    }

    private void unwatch() {
        try {
            if (observedDecor != null) {
                ViewTreeObserver o = observedDecor.getViewTreeObserver();
                if (layoutListener != null) o.removeOnGlobalLayoutListener(layoutListener);
                if (scrollListener != null) o.removeOnScrollChangedListener(scrollListener);
            }
        } catch (Throwable ignored) {}
        observedDecor = null; layoutListener = null; scrollListener = null;
    }

    // ---------- walk ----------

    private void apply() {
        long now = SystemClock.uptimeMillis();
        if (now - lastWalk < 80) {
            if (!walkPending) {
                walkPending = true;
                main.postDelayed(() -> { walkPending = false; apply(); }, 90);
            }
            return;
        }
        lastWalk = now;
        Activity a = margyt().activity();
        if (a == null) return;
        try { walk(a.getWindow().getDecorView()); }
        catch (Throwable t) { log("walk: " + t); }
    }

    private void walk(View v) {
        if (v == null || v.getTag() == INJECT_TAG) return;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            boolean list = isList(g);
            if (list) ensureHook(g, true);
            int n = g.getChildCount();
            for (int i = 0; i < n; i++) walk(g.getChildAt(i));
            if (list) {
                for (int i = 0; i < g.getChildCount(); i++) handleRow(g.getChildAt(i));
            }
            if (isBadge(g)) handleBadge(g);
        } else if (v instanceof TextView && isCompoundBadge((TextView) v)) {
            handleCompound((TextView) v);
        }
    }

    private boolean isList(ViewGroup g) {
        if (g instanceof AbsListView) return true;
        Class<?> c = g.getClass();
        for (int i = 0; i < 6 && c != null; i++, c = c.getSuperclass())
            if (c.getName().contains("RecyclerView")) return true;
        return false;
    }

    private boolean insideList(View v) {
        while (v != null) {
            if (v instanceof ViewGroup && isList((ViewGroup) v)) return true;
            v = v.getParent() instanceof View ? (View) v.getParent() : null;
        }
        return false;
    }

    // ---------- badge detection ----------

    private float dp(float v) {
        return v * margyt().context().getResources().getDisplayMetrics().density;
    }

    private boolean isBadge(ViewGroup g) {
        if (g.getChildCount() < 2 || g.getWidth() == 0) return false;
        if (g.getWidth() > dp(96) || g.getHeight() > dp(48)) return false;
        return findIcon(g) != null && findDigits(g) != null;
    }

    private boolean isCompoundBadge(TextView tv) {
        if (!onlyDigits(tv.getText())) return false;
        for (android.graphics.drawable.Drawable d : tv.getCompoundDrawables())
            if (d != null) return true;
        return false;
    }

    private ImageView findIcon(ViewGroup g) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c instanceof ImageView) return (ImageView) c;
            if (c instanceof ViewGroup) { ImageView r = findIcon((ViewGroup) c); if (r != null) return r; }
        }
        return null;
    }

    private TextView findDigits(ViewGroup g) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c instanceof TextView && onlyDigits(((TextView) c).getText())) return (TextView) c;
            if (c instanceof ViewGroup) { TextView r = findDigits((ViewGroup) c); if (r != null) return r; }
        }
        return null;
    }

    private static boolean onlyDigits(CharSequence s) {
        if (s == null || s.length() == 0) return false;
        boolean any = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '0' && ch <= '9') any = true;
            else if (ch != ' ' && ch != '\u00A0' && ch != ',' && ch != '.') return false;
        }
        return any;
    }

    private static int parseDays(CharSequence s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '0' && ch <= '9') b.append(ch);
        }
        try { return b.length() == 0 ? 0 : Integer.parseInt(b.toString()); }
        catch (NumberFormatException e) { return 0; }
    }

    // ---------- names / keys ----------

    private TextView findName(ViewGroup g) {
        TextView best = null;
        float bestSize = -1;
        int n = g.getChildCount();
        for (int i = 0; i < n; i++) {
            View c = g.getChildAt(i);
            if (c instanceof TextView) {
                TextView tv = (TextView) c;
                if (plausibleName(tv.getText()) && tv.getTextSize() > bestSize) {
                    best = tv; bestSize = tv.getTextSize();
                }
            } else if (c instanceof ViewGroup && c.getTag() != INJECT_TAG) {
                TextView r = findName((ViewGroup) c);
                if (r != null && r.getTextSize() > bestSize) { best = r; bestSize = r.getTextSize(); }
            }
        }
        return best;
    }

    private boolean plausibleName(CharSequence s) {
        if (s == null) return false;
        String t = s.toString().trim();
        if (t.length() < 1 || t.length() > 48 || onlyDigits(t) || isTimeLike(t)) return false;
        String low = t.toLowerCase();
        if (low.contains("отправлено") || low.contains("назад") || low.contains("активность")
                || low.contains("sent") || low.contains("delivered")) return false;
        for (int i = 0; i < t.length(); i++)
            if (Character.isLetter(t.charAt(i))) return true;
        return false;
    }

    private boolean isTimeLike(String s) {
        String t = s.toLowerCase().trim();
        return t.matches(".*\\d{1,2}:\\d{2}.*")
                || t.matches("\\d+\\s*(мин|м|ч|д|дн|нед|h|m|d|w).*")
                || t.matches("^(пн|вт|ср|чт|пт|сб|вс|mon|tue|wed|thu|fri|sat|sun).*")
                || t.equals("вчера") || t.equals("сегодня") || t.equals("yesterday")
                || t.equals("now") || t.equals("сейчас");
    }

    private boolean hasTime(ViewGroup g) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c instanceof TextView && isTimeLike(((TextView) c).getText().toString())) return true;
            if (c instanceof ViewGroup && hasTime((ViewGroup) c)) return true;
        }
        return false;
    }

    private boolean hasBadge(ViewGroup g) {
        if (isBadge(g)) return true;
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c instanceof TextView && isCompoundBadge((TextView) c)) return true;
            if (c instanceof ViewGroup && hasBadge((ViewGroup) c)) return true;
        }
        return false;
    }

    private String keyForBadge(View badge) {
        View v = badge;
        for (int i = 0; i < 7 && v != null; i++) {
            if (v instanceof ViewGroup && v.getHeight() <= dp(240)) {
                TextView name = findName((ViewGroup) v);
                if (name != null) return remember(name);
            }
            v = v.getParent() instanceof View ? (View) v.getParent() : null;
        }
        return null;
    }

    private String rowKey(View row) {
        if (!(row instanceof ViewGroup) || row.getWidth() == 0) return null;
        ViewGroup g = (ViewGroup) row;
        DisplayMetrics dm = margyt().context().getResources().getDisplayMetrics();
        if (g.getHeight() < dp(44) || g.getHeight() > dp(130)) return null;
        if (g.getWidth() < dm.widthPixels * 0.7f) return null;
        if (findIcon(g) == null) return null;
        if (!hasTime(g) && !hasBadge(g)) return null;
        TextView name = findName(g);
        return name == null ? null : remember(name);
    }

    private String remember(TextView name) {
        String raw = name.getText().toString().trim();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (Character.isLetterOrDigit(ch)) b.append(Character.toLowerCase(ch));
        }
        if (b.length() == 0) return null;
        String key = b.toString();
        displayNames.put(key, raw);
        return key;
    }

    // ---------- storage ----------

    private SharedPreferences store() {
        try {
            SharedPreferences p = margyt().accountPrefs();
            if (p != null) return p;
        } catch (Throwable ignored) {}
        return margyt().prefs();
    }

    private int override(String key) {
        if (key == null) return 0;
        if (key.equals(previewKey)) return previewValue;
        return store().getInt(KEY + key, 0);
    }

    private void save(String key, int days) {
        if (days > 0) store().edit().putInt(KEY + key, days).apply();
        else store().edit().remove(KEY + key).apply();
    }

    private void loadLearned() {
        try {
            for (Map.Entry<String, ?> e : margyt().prefs().getAll().entrySet()) {
                if (e.getKey().startsWith(LEARN) && e.getValue() instanceof Integer) {
                    int d = Integer.parseInt(e.getKey().substring(LEARN.length()));
                    learned.put(d, (Integer) e.getValue());
                }
            }
        } catch (Throwable ignored) {}
    }

    private int colorFor(int days) {
        Map.Entry<Integer, Integer> e = learned.floorEntry(days);
        if (e != null) return e.getValue();
        int color = TIERS[0][1];
        for (int[] t : TIERS) if (days >= t[0]) color = t[1];
        return color;
    }

    private void learn(ImageView iv, TextView digits) {
        if (Build.VERSION.SDK_INT < 29 || iv == null) return;
        try {
            ColorFilter cf = iv.getColorFilter();
            if (!(cf instanceof PorterDuffColorFilter) || cf == appliedFilter.get(iv)) return;
            int color = ((PorterDuffColorFilter) cf).getColor();
            int days = parseDays(digits.getText());
            if (days <= 0 || Color.alpha(color) == 0) return;
            Integer old = learned.get(days);
            if (old == null || old != color) {
                learned.put(days, color);
                margyt().prefs().edit().putInt(LEARN + days, color).apply();
            }
        } catch (Throwable ignored) {}
    }

    // ---------- apply / restore (recycling-safe) ----------

    private void handleBadge(ViewGroup badge) {
        TextView digits = findDigits(badge);
        ImageView icon = findIcon(badge);
        String key = keyForBadge(badge);
        if (digits == null || key == null) return;
        int days = override(key);
        if (days > 0) {
            setDigits(digits, days);
            tintIcon(icon, days);
        } else {
            restoreDigits(digits);
            restoreIcon(icon);
            learn(icon, digits);
        }
        if (!insideList(badge)) {
            TextView name = findNameOfHeader(badge);
            if (name != null) ensureHook(name, false);
        }
    }

    private TextView findNameOfHeader(View badge) {
        View v = badge;
        for (int i = 0; i < 7 && v != null; i++) {
            if (v instanceof ViewGroup) {
                TextView n = findName((ViewGroup) v);
                if (n != null) return n;
            }
            v = v.getParent() instanceof View ? (View) v.getParent() : null;
        }
        return null;
    }

    private void handleCompound(TextView tv) {
        String key = keyForBadge(tv);
        if (key == null) return;
        int days = override(key);
        if (days > 0) {
            setDigits(tv, days);
            if (Build.VERSION.SDK_INT >= 23) {
                if (!appliedTint.containsKey(tv)) origTint.put(tv, tv.getCompoundDrawableTintList());
                tv.setCompoundDrawableTintList(ColorStateList.valueOf(colorFor(days)));
                appliedTint.put(tv, true);
            }
        } else {
            restoreDigits(tv);
            if (Build.VERSION.SDK_INT >= 23 && appliedTint.remove(tv) != null) {
                tv.setCompoundDrawableTintList(origTint.remove(tv));
            }
        }
    }

    private void setDigits(TextView tv, int days) {
        String cur = tv.getText().toString();
        String mine = appliedText.get(tv);
        if (mine != null && !mine.equals(cur)) { // нативный ребинд — обновляем оригинал
            origText.put(tv, cur);
            origTextColors.put(tv, tv.getTextColors());
        }
        if (!origText.containsKey(tv)) {
            origText.put(tv, cur);
            origTextColors.put(tv, tv.getTextColors());
        }
        String val = String.valueOf(days);
        if (!val.equals(cur)) tv.setText(val);
        appliedText.put(tv, val);
        int color = colorFor(days);
        if (tv.getCurrentTextColor() != color) tv.setTextColor(color);
    }

    private void restoreDigits(TextView tv) {
        String mine = appliedText.remove(tv);
        if (mine == null) return;
        if (mine.equals(tv.getText().toString())) {
            CharSequence o = origText.get(tv);
            tv.setText(o == null ? "" : o);
            ColorStateList oc = origTextColors.get(tv);
            if (oc != null) tv.setTextColor(oc);
        }
        origText.remove(tv);
        origTextColors.remove(tv);
    }

    private void tintIcon(ImageView iv, int days) {
        if (iv == null) return;
        ColorFilter cur = iv.getColorFilter();
        ColorFilter mine = appliedFilter.get(iv);
        if (mine != null && cur != mine) origFilter.put(iv, cur); // ребинд
        if (!origFilter.containsKey(iv)) origFilter.put(iv, cur);
        ColorFilter nf = new PorterDuffColorFilter(colorFor(days), PorterDuff.Mode.SRC_IN);
        iv.setColorFilter(nf);
        appliedFilter.put(iv, nf);
    }

    private void restoreIcon(ImageView iv) {
        if (iv == null) return;
        ColorFilter mine = appliedFilter.remove(iv);
        if (mine == null) return;
        if (iv.getColorFilter() == mine) iv.setColorFilter(origFilter.get(iv));
        origFilter.remove(iv);
    }

    // ---------- injection (no real badge) ----------

    private void handleRow(View row) {
        String key = rowKey(row);
        ViewGroup g = (ViewGroup) row;
        if (key == null) { removeInjected(g); return; }
        int days = override(key);
        if (days <= 0 || hasBadge(g)) {
            removeInjected(g);
            restoreNameSuffix(g);
            return;
        }
        TextView name = findName(g);
        if (name == null) return;
        if (name.getParent() instanceof LinearLayout
                && ((LinearLayout) name.getParent()).getOrientation() == LinearLayout.HORIZONT
