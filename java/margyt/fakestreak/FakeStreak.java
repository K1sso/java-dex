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
           int color = (Integer) PorterDuffColorFilter.class.getMethod("getColor").invoke(cf);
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
                && ((LinearLayout) name.getParent()).getOrientation() == LinearLayout.HORIZONTAL) {
            LinearLayout parent = (LinearLayout) name.getParent();
            LinearLayout badge = null;
            for (int i = 0; i < parent.getChildCount(); i++) {
                View c = parent.getChildAt(i);
                if (c.getTag() == INJECT_TAG && c instanceof LinearLayout) { badge = (LinearLayout) c; break; }
            }
            if (badge == null) {
                badge = new LinearLayout(name.getContext());
                badge.setOrientation(LinearLayout.HORIZONTAL);
                badge.setTag(INJECT_TAG);
                TextView flame = new TextView(name.getContext());
                flame.setText("🔥");
                flame.setTextSize(13);
                TextView num = new TextView(name.getContext());
                num.setTextSize(12);
                num.setTypeface(Typeface.DEFAULT_BOLD);
                badge.addView(flame);
                badge.addView(num);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.leftMargin = (int) dp(6);
                int idx = Math.min(parent.indexOfChild(name) + 1, parent.getChildCount());
                parent.addView(badge, idx, lp);
            }
            TextView num = (TextView) badge.getChildAt(1);
            num.setText(String.valueOf(days));
            num.setTextColor(colorFor(days));
        } else {
            applyNameSuffix(name, days);
        }
    }

    private void applyNameSuffix(TextView name, int days) {
        String cur = name.getText().toString();
        String mine = appliedName.get(name);
        if (mine != null && !mine.equals(cur)) origName.put(name, cur);
        if (!origName.containsKey(name)) origName.put(name, cur);
        CharSequence base = origName.get(name);
        String val = base + "  🔥" + days;
        if (!val.equals(cur)) name.setText(val);
        appliedName.put(name, val);
    }

    private void restoreNameSuffix(ViewGroup g) {
        TextView name = findName(g);
        if (name == null) return;
        String mine = appliedName.remove(name);
        if (mine != null && mine.equals(name.getText().toString())) {
            CharSequence o = origName.get(name);
            if (o != null) name.setText(o);
        }
        origName.remove(name);
    }

    private void removeInjected(ViewGroup g) {
        for (int i = g.getChildCount() - 1; i >= 0; i--) {
            View c = g.getChildAt(i);
            if (c.getTag() == INJECT_TAG) { g.removeViewAt(i); continue; }
            if (c instanceof ViewGroup) removeInjected((ViewGroup) c);
        }
    }

    // ---------- long-press ----------

    private void ensureHook(View target, boolean containerMode) {
        if (hooks.containsKey(target)) return;
        Hook h = new Hook(target, containerMode);
        h.prev = existingTouch(target);
        hooks.put(target, h);
        prevTouch.put(target, h.prev);
        try { target.setOnTouchListener(h); } catch (Throwable ignored) {}
    }

    private static View.OnTouchListener existingTouch(View v) {
        try {
            Field li = View.class.getDeclaredField("mListenerInfo");
            li.setAccessible(true);
            Object info = li.get(v);
            if (info == null) return null;
            Field f = info.getClass().getDeclaredField("mOnTouchListener");
            f.setAccessible(true);
            return (View.OnTouchListener) f.get(info);
        } catch (Throwable t) { return null; }
    }

    private final class Hook implements View.OnTouchListener {
        final View target;
        final boolean containerMode;
        View.OnTouchListener prev;
        final Handler h = new Handler(Looper.getMainLooper());
        final int slop = ViewConfiguration.get(margyt().context()).getScaledTouchSlop();
        final ArrayList<View> suppressed = new ArrayList<>();
        boolean active;
        float downX, downY;
        Runnable fire;

        Hook(View target, boolean containerMode) {
            this.target = target; this.containerMode = containerMode;
        }

        @Override public boolean onTouch(View v, MotionEvent e) {
            try {
                if (prev != null && prev.onTouch(v, e)) return true;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX(); downY = e.getRawY();
                        String key = resolveKey();
                        if (key == null) { active = false; break; }
                        active = true;
                        suppress();
                        fire = () -> {
                            if (!active) return;
                            active = false;
                            restoreSuppressed();
                            String k = resolveKey();
                            if (k != null) {
                                target.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                                openDialog(k);
                            }
                        };
                        h.postDelayed(fire, ViewConfiguration.getLongPressTimeout());
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (active && (Math.abs(e.getRawX() - downX) > slop
                                || Math.abs(e.getRawY() - downY) > slop)) cancel();
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                    case MotionEvent.ACTION_POINTER_DOWN:
                        cancel();
                        break;
                }
            } catch (Throwable t) { log("touch: " + t); }
            return false; // клик и скролл не трогаем
        }

        String resolveKey() {
            if (!containerMode) {
                return target instanceof TextView ? remember((TextView) target) : null;
            }
            View row = childUnder((ViewGroup) target, downX, downY);
            return row == null ? null : rowKey(row);
        }

        void suppress() {
            View scope = containerMode ? childUnder((ViewGroup) target, downX, downY) : target;
            if (scope != null) suppressTree(scope);
        }

        void suppressTree(View v) {
            if (v.isLongClickable()) { suppressed.add(v); v.setLongClickable(false); }
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) suppressTree(g.getChildAt(i));
            }
        }

        void restoreSuppressed() {
            for (View v : suppressed) try { v.setLongClickable(true); } catch (Throwable ignored) {}
            suppressed.clear();
        }

        void cancel() {
            active = false;
            if (fire != null) h.removeCallbacks(fire);
            restoreSuppressed();
        }
    }

    private View childUnder(ViewGroup g, float rawX, float rawY) {
        View best = null;
        int[] loc = new int[2];
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            c.getLocationOnScreen(loc);
            if (rawX >= loc[0] && rawX <= loc[0] + c.getWidth()
                    && rawY >= loc[1] && rawY <= loc[1] + c.getHeight()) {
                if (best == null || c.getWidth() * c.getHeight() < best.getWidth() * best.getHeight())
                    best = c;
            }
        }
        return best;
    }

    // ---------- dialog ----------

    private void openDialog(final String key) {
        final Activity a = margyt().activity();
        if (a == null || a.isFinishing()) return;
        try {
            int accent = margyt().accentColour();
            if (accent == 0 || accent == -1) accent = 0xFFF48FB1;
            final int acc = accent;
            int round = Math.round(a.getResources().getDisplayMetrics().density);
            int current = store().getInt(KEY + key, 0);

            LinearLayout root = new LinearLayout(a);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(round * 24, round * 24, round * 24, round * 20);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(round * 24);
            bg.setColor(0xFF1E1E20);
            root.setBackground(bg);

            TextView title = new TextView(a);
            title.setText("🔥 Фейковый огонек");
            title.setTextSize(20);
            title.setTextColor(0xFFF7F7F8);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            root.addView(title);

            TextView sub = new TextView(a);
            String dn = displayNames.get(key);
            sub.setText(dn != null ? dn : key);
            sub.setTextSize(13);
            sub.setTextColor(acc);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
            slp.topMargin = round * 4;
            root.addView(sub, slp);

            LinearLayout inputRow = new LinearLayout(a);
            inputRow.setOrientation(LinearLayout.HORIZONTAL);
            inputRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams irlp = new LinearLayout.LayoutParams(-1, -2);
            irlp.topMargin = round * 16;
            root.addView(inputRow, irlp);

            final View dot = new View(a);
            GradientDrawable dotBg = new GradientDrawable();
            dotBg.setShape(GradientDrawable.OVAL);
            dotBg.setColor(current > 0 ? colorFor(current) : 0xFF55555A);
            dot.setBackground(dotBg);
            inputRow.addView(dot, new LinearLayout.LayoutParams(round * 18, round * 18));

            final EditText input = new EditText(a);
            input.setInputType(InputType.TYPE_CLASS_NUMBER);
            input.setHint("Количество дней");
            input.setHintTextColor(0xFF8A8A90);
            input.setTextColor(0xFFF7F7F8);
            input.setTextSize(18);
            input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(10)});
            if (current > 0) { input.setText(String.valueOf(current)); input.setSelection(input.getText().length()); }
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, -2, 1f);
            ilp.leftMargin = round * 12;
            inputRow.addView(input, ilp);

            TextView hint = new TextView(a);
            hint.setText("Любое целое ≥ 1. Сброс вернёт настоящее состояние TikTok.");
            hint.setTextSize(12);
            hint.setTextColor(0xFFB0B0B5);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-2, -2);
            hlp.topMargin = round * 8;
            root.addView(hint, hlp);

            LinearLayout buttons = new LinearLayout(a);
            buttons.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
            blp.topMargin = round * 18;
            root.addView(buttons, blp);

            final Dialog dialog = new Dialog(a);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setContentView(root);
            Window w = dialog.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new ColorDrawable(0));
                WindowManager.LayoutParams wa = w.getAttributes();
                wa.width = Math.min(a.getResources().getDisplayMetrics().widthPixels - round * 48, round * 380);
                wa.height = -2;
                w.setAttributes(wa);
            }
            dialog.setCanceledOnTouchOutside(false);

            input.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void afterTextChanged(Editable s) {
                    try {
                        int v = parsePositive(s.toString());
                        previewKey = key;
                        previewValue = Math.max(v, 0);
                        ((GradientDrawable) dot.getBackground())
                                .setColor(v > 0 ? colorFor(v) : 0xFF55555A);
                        apply();
                    } catch (Throwable ignored) {}
                }
            });

            Button reset = makeButton(a, "Сбросить", false, acc, round);
            Button cancel = makeButton(a, "Отмена", false, acc, round);
            Button ok = makeButton(a, "Подтвердить", true, acc, round);
            reset.setEnabled(current > 0);

            reset.setOnClickListener(v -> {
                try {
                    save(key, 0);           // только локальный ключ, сервер не трогаем
                    previewKey = null;
                    apply();
                    dialog.dismiss();
                } catch (Throwable t) { log("reset: " + t); }
            });
            cancel.setOnClickListener(v -> dialog.dismiss());
            ok.setOnClickListener(v -> {
                try {
                    int days = parsePositive(input.getText().toString());
                    if (days < 1) { input.setError("Целое число ≥ 1"); return; }
                    save(key, days);
                    previewKey = null;
                    apply();
                    dialog.dismiss();
                } catch (Throwable t) { log("save: " + t); }
            });

            LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, -2, 1f);
            LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, -2, 1f);
            b2.leftMargin = round * 8;
            LinearLayout.LayoutParams b3 = new LinearLayout.LayoutParams(0, -2, 1.3f);
            b3.leftMargin = round * 8;
            buttons.addView(reset, b1);
            buttons.addView(cancel, b2);
            buttons.addView(ok, b3);

            dialog.setOnDismissListener(d -> {
                if (key.equals(previewKey)) { previewKey = null; apply(); }
            });
            dialog.show();
        } catch (Throwable t) { log("dialog: " + t); }
    }

    private static int parsePositive(String s) {
        try {
            long v = Long.parseLong(s.trim());
            if (v < 1) return 0;
            return (int) Math.min(v, Integer.MAX_VALUE);
        } catch (NumberFormatException e) { return 0; }
    }

    private static Button makeButton(Context c, String text, boolean filled, int accent, int round) {
        Button b = new Button(c);
        b.setText(text);
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setSingleLine(true);
        b.setTextColor(filled ? 0xFFFFFFFF : accent);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(round * 18);
        if (filled) g.setColor(accent);
        else { g.setColor(0); g.setStroke(Math.max(1, round), accent); }
        b.setBackground(g);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(round * 4, round * 10, round * 4, round * 10);
        return b;
    }

    // ---------- teardown ----------

    private void restoreAll() {
        for (TextView tv : new ArrayList<>(appliedText.keySet())) restoreDigits(tv);
        for (ImageView iv : new ArrayList<>(appliedFilter.keySet())) restoreIcon(iv);
        if (Build.VERSION.SDK_INT >= 23) {
            for (TextView tv : new ArrayList<>(appliedTint.keySet())) {
                tv.setCompoundDrawableTintList(origTint.get(tv));
            }
        }
        appliedTint.clear(); origTint.clear();
        for (TextView tv : new ArrayList<>(appliedName.keySet())) {
            CharSequence o = origName.get(tv);
            if (o != null && appliedName.get(tv).equals(tv.getText().toString())) tv.setText(o);
        }
        appliedName.clear(); origName.clear();
        Activity a = margyt().activity();
        if (a != null) removeInjected((ViewGroup) a.getWindow().getDecorView());
        for (Map.Entry<View, Hook> e : hooks.entrySet()) {
            try { e.getKey().setOnTouchListener(prevTouch.get(e.getKey())); } catch (Throwable ignored) {}
        }
        hooks.clear(); prevTouch.clear();
        previewKey = null;
    }

    private void log(String s) {
        try { margyt().log("fakestreak: " + s); } catch (Throwable ignored) {}
    }
  }
