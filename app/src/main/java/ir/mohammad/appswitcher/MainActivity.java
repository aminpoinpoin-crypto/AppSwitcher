package ir.mohammad.appswitcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class MainActivity extends Activity {
    private static final String KEY_VER = "v";
    private static final String CHROME = "com.android.chrome";
    private static final String[] FIREFOX = {
            "org.mozilla.firefox", "org.mozilla.firefox_beta",
            "org.mozilla.fenix", "org.mozilla.fennec_aurora"};
    private static final String ADOBE_READER = "com.adobe.reader";

    private SharedPreferences sp;
    private TextView examName, ansName;

    /** یک برنامه‌ی قابل‌اجرا روی دستگاه. */
    private static class Item {
        String pkg, label;
        boolean suggested;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences(SwitcherService.PREFS, MODE_PRIVATE);
        setupDefaults();
        buildUi();

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
        refresh();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        refresh();
    }

    // ---------- پیش‌فرض‌ها ----------

    /** بوک‌یار = فایرفاکس، ادوبی = Adobe Acrobat؛ هر دو بعداً قابل تغییرند. */
    private void setupDefaults() {
        String exam = sp.getString(SwitcherService.KEY_EXAM, null);
        // نسخه‌ی ۱ خودکار Chrome گذاشته بود؛ اگر فایرفاکس هست، جایگزین شود
        if (sp.getInt(KEY_VER, 1) < 2 && CHROME.equals(exam) && findFirefox() != null) {
            exam = null;
        }
        if (exam == null) {
            String d = findFirefox();
            if (d == null && installed(CHROME)) d = CHROME;
            if (d != null) sp.edit().putString(SwitcherService.KEY_EXAM, d).apply();
        }
        if (sp.getString(SwitcherService.KEY_ANS, null) == null) {
            String d = findAdobe();
            if (d != null) sp.edit().putString(SwitcherService.KEY_ANS, d).apply();
        }
        sp.edit().putInt(KEY_VER, 2).apply();
    }

    private String findFirefox() {
        for (String p : FIREFOX) {
            if (installed(p)) return p;
        }
        return null;
    }

    private String findAdobe() {
        if (installed(ADOBE_READER)) return ADOBE_READER;
        String only = null;
        int n = 0;
        for (Item it : launchableApps()) {
            if (it.pkg.startsWith("com.adobe.")) {
                only = it.pkg;
                n++;
            }
        }
        return n == 1 ? only : null;
    }

    // ---------- رابط ----------

    private void buildUi() {
        int p = dp(20);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(p, p, p, p);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        root.addView(text("جابه‌جایی سریع بین بوک‌یار و ادوبی", 22, true));
        root.addView(text("نوتیفیکیشن دائمی با دو دکمه‌ی «بوک‌یار» و «ادوبی» ساخته می‌شود. "
                + "هر دکمه برنامه را همان‌طور که رها کرده بودی (همان صفحه) جلو می‌آورد.", 14, false));

        root.addView(text("\nدکمه‌ی «بوک‌یار» (فایرفاکس)", 16, true));
        examName = text("", 15, false);
        root.addView(examName);
        root.addView(button("انتخاب برنامه‌ی بوک‌یار", v -> pick(SwitcherService.KEY_EXAM)));

        root.addView(text("\nدکمه‌ی «ادوبی»", 16, true));
        ansName = text("", 15, false);
        root.addView(ansName);
        root.addView(button("انتخاب برنامه‌ی ادوبی", v -> pick(SwitcherService.KEY_ANS)));

        root.addView(text("\nحالت نوتیفیکیشن", 16, true));
        RadioGroup rg = new RadioGroup(this);
        RadioButton rShow = new RadioButton(this);
        rShow.setId(1001);
        rShow.setText("همیشه نمایان (آیکون در نوار بالا دیده شود)");
        RadioButton rHide = new RadioButton(this);
        rHide.setId(1002);
        rHide.setText("مخفی در بالا؛ فقط با کشیدن صفحه به پایین دیده شود");
        rg.addView(rShow);
        rg.addView(rHide);
        rg.check("hide".equals(sp.getString(SwitcherService.KEY_MODE, "show")) ? 1002 : 1001);
        rg.setOnCheckedChangeListener((g, id) -> {
            sp.edit().putString(SwitcherService.KEY_MODE, id == 1002 ? "hide" : "show").apply();
            // برای اعمال کامل تغییر حالت، نوتیفیکیشن از نو ساخته می‌شود
            SwitcherService.stop(this);
            refresh();
        });
        root.addView(rg);

        root.addView(text("\n", 8, false));
        root.addView(button("نمایش / به‌روزرسانی نوتیفیکیشن", v -> {
            sp.edit().putBoolean(SwitcherService.KEY_ON, true).apply();
            SwitcherService.stop(this);
            refresh();
            Toast.makeText(this, "پرده‌ی اعلان‌ها را از بالا پایین بکش", Toast.LENGTH_SHORT).show();
        }));
        root.addView(button("حذف نوتیفیکیشن", v -> {
            sp.edit().putBoolean(SwitcherService.KEY_ON, false).apply();
            SwitcherService.stop(this);
        }));
        if (Build.VERSION.SDK_INT >= 23) {
            root.addView(button("تنظیم باتری (تا سیستم سرویس را نبندد)", v -> {
                try {
                    startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                } catch (Exception e) {
                    Toast.makeText(this, "این گزینه در این دستگاه نیست", Toast.LENGTH_SHORT).show();
                }
            }));
        }

        root.addView(text("\nنکته: هر دو برنامه باید قبلاً یک بار باز شده باشند؛ "
                + "برنامه‌ای که کاملاً بسته (swipe از Recent) شود، از صفحه‌ی اصلی خودش شروع می‌شود.", 13, false));

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        setContentView(sv);
    }

    private void refresh() {
        examName.setText(label(sp.getString(SwitcherService.KEY_EXAM, null)));
        ansName.setText(label(sp.getString(SwitcherService.KEY_ANS, null)));
        boolean ready = sp.getBoolean(SwitcherService.KEY_ON, true)
                && sp.getString(SwitcherService.KEY_EXAM, null) != null
                && sp.getString(SwitcherService.KEY_ANS, null) != null;
        if (ready) {
            try {
                SwitcherService.start(this);
            } catch (Exception e) {
                Toast.makeText(this, "شروع سرویس ممکن نشد", Toast.LENGTH_SHORT).show();
            }
        }
    }

    // ---------- انتخاب برنامه ----------

    private List<Item> launchableApps() {
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> all = pm.queryIntentActivities(main, 0);
        List<Item> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ResolveInfo ri : all) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(getPackageName()) || !seen.add(pkg)) continue;
            Item it = new Item();
            it.pkg = pkg;
            it.label = ri.loadLabel(pm).toString();
            out.add(it);
        }
        return out;
    }

    private void pick(String key) {
        boolean forExam = SwitcherService.KEY_EXAM.equals(key);
        List<Item> items = launchableApps();
        for (Item it : items) {
            // برنامه‌های مرتبط (فایرفاکس / ادوبی) بالای فهرست با ستاره
            it.suggested = forExam ? it.pkg.startsWith("org.mozilla.")
                    : it.pkg.startsWith("com.adobe.");
        }
        Collections.sort(items, (a, c) -> {
            if (a.suggested != c.suggested) return a.suggested ? -1 : 1;
            return a.label.compareToIgnoreCase(c.label);
        });

        final String[] names = new String[items.size()];
        final String[] pkgs = new String[items.size()];
        for (int i = 0; i < items.size(); i++) {
            Item it = items.get(i);
            names[i] = (it.suggested ? "★ " : "") + it.label;
            pkgs[i] = it.pkg;
        }
        new AlertDialog.Builder(this)
                .setTitle(forExam ? "برنامه‌ی بوک‌یار (فایرفاکس)" : "برنامه‌ی ادوبی")
                .setItems(names, (d, which) -> {
                    sp.edit().putString(key, pkgs[which])
                            .putBoolean(SwitcherService.KEY_ON, true).apply();
                    refresh();
                })
                .show();
    }

    private String label(String pkg) {
        if (pkg == null) return "انتخاب نشده";
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg + " (نصب نیست)";
        }
    }

    private boolean installed(String pkg) {
        return getPackageManager().getLaunchIntentForPackage(pkg) != null;
    }

    private TextView text(String s, int sizeSp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setGravity(Gravity.START);
        if (bold) t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        return t;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setOnClickListener(l);
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
