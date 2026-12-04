package ir.mohammad.appswitcher;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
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
    private static final String[] CHROME = {
            "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary"};
    private static final String ADOBE_READER = "com.adobe.reader";

    private SharedPreferences sp;
    private TextView examName, ansName, usageInfo, pwaName;
    private Button usageBtn;
    private CheckBox overlayCb;
    private TextView overlayInfo;
    private Button overlayBtn;
    private EditText urlEdit;
    private boolean urlDirty = false;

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
    protected void onResume() {
        super.onResume();
        // بعد از برگشتن از تنظیمات (اجازه‌ی دسترسی به مصرف برنامه‌ها) وضعیت به‌روز شود
        updateUsageUi();
        updateOverlayUi();
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        // لینک شورتکات عوض شده؛ دکمه‌ی نوتیفیکیشن با لینک جدید ساخته شود
        if (urlDirty) {
            urlDirty = false;
            refresh();
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        refresh();
    }

    // ---------- پیش‌فرض‌ها ----------

    /** بوک‌یار = کروم، ادوبی = Adobe Acrobat؛ هر دو بعداً قابل تغییرند. */
    private void setupDefaults() {
        String exam = sp.getString(SwitcherService.KEY_EXAM, null);
        // نسخه‌های قبلی فایرفاکس را پیش‌فرض می‌گذاشتند؛ حالا کروم جایگزین می‌شود
        boolean oldFirefox = sp.getInt(KEY_VER, 1) < 3
                && exam != null && exam.startsWith("org.mozilla.");
        if (exam == null || oldFirefox) {
            String d = findChrome();
            if (d != null) sp.edit().putString(SwitcherService.KEY_EXAM, d).apply();
        }
        if (sp.getString(SwitcherService.KEY_ANS, null) == null) {
            String d = findAdobe();
            if (d != null) sp.edit().putString(SwitcherService.KEY_ANS, d).apply();
        }
        sp.edit().putInt(KEY_VER, 3).apply();
    }

    private String findChrome() {
        for (String p : CHROME) {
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

        root.addView(text("جابه‌جایی سریع بین بوک‌یار، ادوبی و برنامه‌های باز", 22, true));
        root.addView(text("نوتیفیکیشن دائمی ساخته می‌شود تا بدون دکمه‌ی Recent بین برنامه‌ها جابه‌جا شوی. "
                + "هر دکمه برنامه را همان‌طور که رها کرده بودی جلو می‌آورد.", 14, false));

        // --- بوک‌یار (کروم) ---
        root.addView(text("\nدکمه‌ی «بوک‌یار» (کروم)", 16, true));
        examName = text("", 15, false);
        root.addView(examName);
        root.addView(button("انتخاب برنامه‌ی بوک‌یار", v -> pick(SwitcherService.KEY_EXAM)));
        root.addView(text("در حالت «شناسایی خودکار» لازم نیست چیزی انتخاب کنی؛ این بخش فقط وقتی "
                + "استفاده می‌شود که برنامه‌ی آزمون هنوز شناسایی نشده باشد.", 12, false));

        // --- میانبر وب (PWA) ---
        root.addView(text("\nمیانبر وب (PWA) بوک‌یار", 16, true));
        pwaName = text("", 15, false);
        root.addView(pwaName);
        root.addView(button("انتخاب میانبر وب (PWA)", v -> pickPwa()));
        root.addView(text("وقتی میانبر وب پیدا یا انتخاب شود، دکمه‌ی بوک‌یار به‌جای کروم مستقیم همان را "
                + "باز می‌کند (همان‌طور که رها کرده بودی). حالت «خودکار» میانبری را برمی‌دارد که آدرسش با "
                + "لینک پایین یکی باشد.", 12, false));
        root.addView(button("دیدن آخرین برنامه‌هایی که سیستم دیده (عیب‌یابی)", v -> showRecent()));

        RadioGroup rgLink = new RadioGroup(this);
        RadioButton rLink = new RadioButton(this);
        rLink.setId(1003);
        rLink.setText("باز کردن لینک بالا (فقط وقتی کروم بسته است یا می‌خواهی از صفحه‌ی اول شروع کنی)");
        RadioButton rAsIs = new RadioButton(this);
        rAsIs.setId(1004);
        rAsIs.setText("برگشت به آخرین جایی که بودی (همان تب و همان صفحه‌ی آزمون) — پیشنهادی");
        rgLink.addView(rLink);
        rgLink.addView(rAsIs);
        rgLink.check(sp.getBoolean(SwitcherService.KEY_LINK, false) ? 1003 : 1004);
        rgLink.setOnCheckedChangeListener((g, id) -> {
            sp.edit().putBoolean(SwitcherService.KEY_LINK, id == 1003).apply();
            refresh();
        });
        root.addView(rgLink);

        root.addView(text("لینک (برای حالت اول):", 13, false));
        urlEdit = new EditText(this);
        urlEdit.setSingleLine(true);
        urlEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlEdit.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        urlEdit.setGravity(Gravity.START);
        urlEdit.setText(sp.getString(SwitcherService.KEY_URL, SwitcherService.DEFAULT_URL));
        urlEdit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                sp.edit().putString(SwitcherService.KEY_URL, s.toString().trim()).apply();
                urlDirty = true;
            }
        });
        root.addView(urlEdit);

        // --- ادوبی ---
        root.addView(text("\nدکمه‌ی «ادوبی»", 16, true));
        ansName = text("", 15, false);
        root.addView(ansName);
        root.addView(button("انتخاب برنامه‌ی ادوبی", v -> pick(SwitcherService.KEY_ANS)));

        // --- نوع نوتیفیکیشن ---
        root.addView(text("\nنوع نوتیفیکیشن", 16, true));
        RadioGroup rgView = new RadioGroup(this);
        RadioButton rAuto = new RadioButton(this);
        rAuto.setId(1007);
        rAuto.setText("شناسایی خودکار: دکمه‌ی بوک‌یار خودش برنامه‌ی آزمون را پیدا می‌کند "
                + "(جدیدترین برنامه به‌جز این برنامه و ادوبی) — پیشنهادی");
        RadioButton rTwo = new RadioButton(this);
        rTwo.setId(1005);
        rTwo.setText("دو دکمه‌ی ثابت: برنامه‌ی انتخابی بوک‌یار و ادوبی");
        RadioButton rApps = new RadioButton(this);
        rApps.setId(1006);
        rApps.setText("برنامه‌های باز (به‌جز همین برنامه و ادوبی)");
        rgView.addView(rAuto);
        rgView.addView(rTwo);
        rgView.addView(rApps);
        String vm = SwitcherService.viewMode(this);
        rgView.check("apps".equals(vm) ? 1006 : "two".equals(vm) ? 1005 : 1007);
        rgView.setOnCheckedChangeListener((g, id) -> {
            sp.edit().putString(SwitcherService.KEY_VIEW,
                    id == 1006 ? "apps" : id == 1005 ? "two" : "auto").apply();
            updateUsageUi();
            refresh();
        });
        root.addView(rgView);

        usageInfo = text("", 13, false);
        root.addView(usageInfo);
        usageBtn = button("دادن اجازه‌ی دسترسی به مصرف برنامه‌ها", v -> {
            try {
                startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
            } catch (Exception e) {
                Toast.makeText(this, "این گزینه در این دستگاه نیست", Toast.LENGTH_SHORT).show();
            }
        });
        root.addView(usageBtn);
        updateUsageUi();

        // --- نمایش آیکون ---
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

        // --- نوار شناور بالای صفحه ---
        root.addView(text("\nنوار شناور بالای صفحه", 16, true));
        root.addView(text("پاپ‌آپ نوتیفیکیشن بعد از چند ثانیه خودش جمع می‌شود و اندروید اجازه نمی‌دهد بماند. "
                + "این نوار روی همه‌ی برنامه‌ها (حتی داخل بوک‌یار و ادوبی) می‌ماند و همان دکمه‌های "
                + "جابه‌جایی را دارد. با کشیدن آن را هر جای صفحه ببر. پشت دکمه‌ها نامرئی است و فقط نوشته‌ی کم‌نور دیده می‌شود. دکمه‌ی «–» آن را کوچک می‌کند "
                + "و «⇄» دوباره بازش می‌کند. اندازه‌اش خودکار با صفحه‌ی دستگاه و چرخش آن می‌خواند.", 13, false));
        overlayCb = new CheckBox(this);
        overlayCb.setText("نمایش نوار شناور بالای صفحه");
        overlayCb.setChecked(sp.getBoolean(SwitcherService.KEY_OVERLAY, false));
        overlayCb.setOnCheckedChangeListener((v, on) -> {
            sp.edit().putBoolean(SwitcherService.KEY_OVERLAY, on).apply();
            if (on && !SwitcherService.canOverlay(this)) openOverlaySettings();
            updateOverlayUi();
            refresh();
        });
        root.addView(overlayCb);
        overlayInfo = text("برای نمایش روی برنامه‌های دیگر باید اجازه‌ی «نمایش روی برنامه‌های دیگر» "
                + "(Display over other apps) را برای این برنامه روشن کنی.", 13, false);
        root.addView(overlayInfo);
        overlayBtn = button("دادن اجازه‌ی نمایش روی برنامه‌های دیگر", v -> openOverlaySettings());
        root.addView(overlayBtn);

        // --- رنگ نوشته‌ی نوار ---
        root.addView(text("\nرنگ نوشته‌ی نوار شناور", 14, true));
        final String[] colNames = {"آبی‌خاکستری ملایم (پیشنهادی)", "سبز مریم‌گلی", "شنی گرم",
                "خاکستری خنثی", "خاکستری روشن (برای صفحه‌ی تیره)"};
        RadioGroup rgCol = new RadioGroup(this);
        for (int i = 0; i < colNames.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setId(2000 + i);
            rb.setText(colNames[i]);
            rb.setTextColor(SwitcherService.TXT_COLORS[i]); // پیش‌نمایش همان رنگ
            rgCol.addView(rb);
        }
        rgCol.check(2000 + Math.max(0, Math.min(colNames.length - 1,
                sp.getInt(SwitcherService.KEY_TXT, 0))));
        rgCol.setOnCheckedChangeListener((g, id) -> {
            sp.edit().putInt(SwitcherService.KEY_TXT, id - 2000).apply();
            refresh();
        });
        root.addView(rgCol);

        root.addView(button("بازگرداندن نوار به جای اول", v -> {
            sp.edit().remove("posx_f").remove("posy_f").remove("posx_m").remove("posy_m")
                    .putBoolean(SwitcherService.KEY_MINI, false).apply();
            refresh();
        }));
        updateOverlayUi();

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

        // --- بستن همه ---
        root.addView(text("\nبستن برنامه‌ها", 16, true));
        root.addView(button("بستن همه‌ی برنامه‌های باز", v -> confirmCloseAll()));

        root.addView(text("\nنکته: هر دو برنامه باید قبلاً یک بار باز شده باشند؛ "
                + "برنامه‌ای که کاملاً بسته شود، از صفحه‌ی اصلی خودش شروع می‌شود.", 13, false));

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        setContentView(sv);
    }

    private void updateUsageUi() {
        if (usageInfo == null || usageBtn == null) return;
        boolean apps = SwitcherService.usesUsage(this);
        boolean ok = SwitcherService.hasUsageAccess(this);
        usageInfo.setVisibility(apps ? View.VISIBLE : View.GONE);
        usageBtn.setVisibility(apps && !ok ? View.VISIBLE : View.GONE);
        usageInfo.setText(ok
                ? "اجازه‌ی دسترسی داده شده ✓"
                : "برای شناسایی برنامه‌های باز، باید «دسترسی به مصرف برنامه‌ها» را برای این برنامه روشن کنی: "
                + "دکمه‌ی زیر را بزن، «جابه‌جایی سریع» را پیدا کن و اجازه بده. تا آن موقع همان دو دکمه نمایش داده می‌شود.");
    }

    private void openOverlaySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            Toast.makeText(this, "این گزینه در این دستگاه نیست", Toast.LENGTH_SHORT).show();
        }
    }

    private void updateOverlayUi() {
        if (overlayCb == null) return;
        boolean need = overlayCb.isChecked() && !SwitcherService.canOverlay(this);
        overlayInfo.setVisibility(need ? View.VISIBLE : View.GONE);
        overlayBtn.setVisibility(need ? View.VISIBLE : View.GONE);
    }

    private String pwaStatus() {
        String chosen = sp.getString(SwitcherService.KEY_PWA, null);
        if ("none".equals(chosen)) return "خاموش (دکمه‌ی بوک‌یار خود کروم را باز می‌کند)";
        String pkg = SwitcherService.pwaPackage(this);
        if (pkg == null) return "پیدا نشد (فعلاً کروم باز می‌شود)";
        return (chosen != null ? "انتخاب‌شده: " : "خودکار: ") + label(pkg);
    }

    private void refresh() {
        SwitcherService.resetPwaCache();
        pwaName.setText(pwaStatus());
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

    // ---------- بستن همه ----------

    private void confirmCloseAll() {
        new AlertDialog.Builder(this)
                .setTitle("بستن همه‌ی برنامه‌ها")
                .setMessage("همه‌ی برنامه‌های باز (از جمله کروم و ادوبی) بسته می‌شوند و کار ذخیره‌نشده‌ی "
                        + "آن‌ها از بین می‌رود. ادامه بدهم؟")
                .setPositiveButton("بستن همه", (d, w) -> closeAll())
                .setNegativeButton("انصراف", null)
                .show();
    }

    /** پردازش‌های همه‌ی برنامه‌های قابل‌اجرا (به‌جز همین برنامه و صفحه‌ی اصلی) را می‌بندد. */
    private void closeAll() {
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        Set<String> targets = SwitcherService.launchablePackages(this);
        targets.removeAll(SwitcherService.homePackages(this));
        int n = 0;
        for (String pkg : targets) {
            try {
                am.killBackgroundProcesses(pkg);
                n++;
            } catch (Exception ignored) {
            }
        }
        // فهرست «برنامه‌های باز» از حالا از نو شروع شود
        sp.edit().putLong(SwitcherService.KEY_CLEARED, System.currentTimeMillis()).apply();
        refresh();
        Toast.makeText(this, "دستور بستن " + n + " برنامه ارسال شد", Toast.LENGTH_LONG).show();
    }

    // ---------- میانبر وب (PWA) ----------

    private void pickPwa() {
        List<String> pk = SwitcherService.webApks(this);
        final List<String> keys = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        names.add("خودکار (تشخیص با لینک بوک‌یار)");
        keys.add(null);
        names.add("هیچ — خود کروم باز شود");
        keys.add("none");
        for (String p : pk) {
            names.add(label(p));
            keys.add(p);
        }
        if (pk.isEmpty()) {
            Toast.makeText(this, "میانبر وب نصب‌شده‌ای پیدا نشد؛ شاید آیکون فقط یک میانبر ساده‌ی کروم است",
                    Toast.LENGTH_LONG).show();
        }
        new AlertDialog.Builder(this)
                .setTitle("میانبر وب (PWA) بوک‌یار")
                .setItems(names.toArray(new String[0]), (d, which) -> {
                    String k = keys.get(which);
                    SharedPreferences.Editor ed = sp.edit();
                    if (k == null) ed.remove(SwitcherService.KEY_PWA);
                    else ed.putString(SwitcherService.KEY_PWA, k);
                    ed.putBoolean(SwitcherService.KEY_ON, true).apply();
                    refresh();
                })
                .show();
    }

    private void showRecent() {
        if (!SwitcherService.hasUsageAccess(this)) {
            Toast.makeText(this, "اول «دسترسی به مصرف برنامه‌ها» را روشن کن", Toast.LENGTH_LONG).show();
            return;
        }
        List<String> r = SwitcherService.recentForeground(this, 12);
        StringBuilder sb = new StringBuilder();
        for (String x : r) sb.append(x).append("\n\n");
        if (r.isEmpty()) sb.append("چیزی ثبت نشده است.");
        new AlertDialog.Builder(this)
                .setTitle("آخرین برنامه‌ها (جدیدترین بالا)")
                .setMessage(sb.toString())
                .setPositiveButton("باشه", null)
                .show();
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
            // برنامه‌های مرتبط (کروم / ادوبی) بالای فهرست با ستاره
            it.suggested = forExam ? (SwitcherService.isChrome(it.pkg) || SwitcherService.isWebApk(it.pkg))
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
                .setTitle(forExam ? "برنامه‌ی بوک‌یار (کروم)" : "برنامه‌ی ادوبی")
                .setItems(names, (d, which) -> {
                    SharedPreferences.Editor ed = sp.edit();
                    ed.putString(key, pkgs[which]).putBoolean(SwitcherService.KEY_ON, true);
                    // اگر خود میانبر وب را به‌عنوان بوک‌یار انتخاب کرد، همان PWA بوک‌یار هم هست
                    if (forExam && SwitcherService.isWebApk(pkgs[which])) {
                        ed.putString(SwitcherService.KEY_PWA, pkgs[which]);
                    }
                    ed.apply();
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
