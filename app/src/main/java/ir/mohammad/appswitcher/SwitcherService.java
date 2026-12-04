package ir.mohammad.appswitcher;

import android.app.AppOpsManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.RemoteViews;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * نوتیفیکیشن دائمی. دو حالت دارد:
 * «two»  = دو دکمه‌ی بزرگ: بوک‌یار (کروم) و ادوبی
 * «apps» = آخرین برنامه‌های بازشده (بدون این برنامه و ادوبی) به‌صورت دکمه
 */
public class SwitcherService extends Service {
    static final String PREFS = "p";
    static final String KEY_EXAM = "exam";
    static final String KEY_ANS = "answer";
    static final String KEY_ON = "on";
    static final String KEY_MODE = "mode"; // "show" = همیشه نمایان، "hide" = مخفی تا کشیدن صفحه
    static final String KEY_VIEW = "view"; // "auto" (پیش‌فرض) | "two" | "apps"
    static final String KEY_AUTO_LAST = "autolast"; // آخرین برنامه‌ی آزمونِ شناسایی‌شده
    static final String KEY_LINK = "link"; // true = کروم با لینک شورتکات باز شود
    static final String KEY_URL = "url";
    static final String KEY_CLEARED = "cleared"; // زمان آخرین «بستن همه»
    static final String KEY_OVERLAY = "overlay"; // true = نوار شناور بالای صفحه
    static final String KEY_MINI = "mini"; // true = نوار شناور کوچک‌شده
    static final String KEY_TXT = "txtcol"; // شماره‌ی رنگ نوشته‌ی نوار شناور (از TXT_COLORS)
    static final String KEY_PWA = "pwa"; // بسته‌ی میانبر وب (PWA) بوک‌یار؛ null = خودکار، "none" = خاموش

    static final String DEFAULT_URL = "http://192.168.1.100:8000/";
    /** همان extra ای که شورتکات صفحه‌ی اصلی کروم می‌گذارد: اگر تبی با همین لینک باز است همان را جلو بیاور. */
    private static final String EXTRA_REUSE_TAB = "REUSE_URL_MATCHING_TAB_ELSE_NEW_TAB";

    private static final String CHANNEL_SHOW = "switcher_show";
    private static final String CHANNEL_HIDE = "switcher_hide";
    private static final int NOTIF_ID = 1;
    private static final int MAX_APPS = 4;
    private static final long POLL_MS = 3000;
    private static final long LOOKBACK_MS = 12L * 60 * 60 * 1000;

    private static final int[] APP_SLOTS = {R.id.app1, R.id.app2, R.id.app3, R.id.app4};

    /** میانبرهای وب نصب‌شده از کروم (WebAPK) هر کدام یک بسته‌ی جدا با این پیشوند هستند. */
    private static final String WEBAPK_PREFIX = "org.chromium.webapk.";
    /** آخرین صفحه‌ی (Activity) دیده‌شده‌ی هر برنامه؛ برای باز کردن برنامه‌هایی که intent لانچر ندارند. */
    private static final Map<String, String> LAST_CLASS = new HashMap<>();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private String lastKey = null;
    private boolean receiverOn = false;

    // نوار شناور
    private WindowManager wm;
    private LinearLayout bar;   // کل نوار
    private LinearLayout row;   // دکمه‌های برنامه‌ها
    private TextView miniBtn;   // دکمه‌ی کوچک/بزرگ کردن
    private GradientDrawable barBg;
    private boolean barAttached = false;
    private boolean barDragging = false;
    private List<String> lastApps = null;

    // رنگ‌های ملایم و کم‌نور تا توی چشم نزنند
    private static final int COL_BAR = 0x00000000; // پشت دکمه‌ها نامرئی
    private static final int COL_EXAM = 0x00000000; // بی‌رنگ
    private static final int COL_ANS = 0x00000000;  // بی‌رنگ (بدون قرمز)
    /**
     * رنگ نوشته‌ی دکمه‌ها (پشتشان نامرئی است). همه کم‌اشباع و با روشنایی متوسط‌اند تا نه چشم را بزنند
     * و نه حواس را از سؤال پرت کنند، ولی هم روی صفحه‌ی سفید و هم تیره خوانا بمانند.
     */
    static final int[] TXT_COLORS = {
            0xFF677A8E, // آبی‌خاکستری (پیش‌فرض)
            0xFF5F8270, // سبز مریم‌گلی
            0xFF8C7A5B, // شنی گرم
            0xFF7C8085, // خاکستری خنثی
            0xFFAEB3BA, // خاکستری روشن (برای صفحه‌ی تیره)
    };
    private static final int COL_NEUTRAL = 0x00000000; // بی‌رنگ
    private static final int COL_MINI_SMALL = 0x00000000; // بی‌رنگ

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            update();
            handler.postDelayed(this, POLL_MS);
        }
    };

    private final BroadcastReceiver screenRx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            handler.removeCallbacks(tick);
            if (Intent.ACTION_SCREEN_ON.equals(i.getAction())) {
                handler.post(tick);
            }
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        boolean watch = usesUsage(this);
        List<String> apps = watch ? readApps(this, isAutoMode(this)) : null;
        lastKey = key(apps);

        Notification n = build(this, apps);
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, n);
        }
        syncOverlay(apps);

        handler.removeCallbacks(tick);
        if (watch) {
            if (!receiverOn) {
                IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
                f.addAction(Intent.ACTION_SCREEN_OFF);
                registerReceiver(screenRx, f);
                receiverOn = true;
            }
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm == null || pm.isInteractive()) {
                handler.postDelayed(tick, POLL_MS);
            }
        } else {
            stopReceiver();
        }
        return START_STICKY;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // چرخش صفحه: اندازه و جای نوار از نو محاسبه شود
        if (bar != null) {
            removeOverlay();
            syncOverlay(lastApps);
        }
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(tick);
        stopReceiver();
        removeOverlay();
        super.onDestroy();
    }

    private void stopReceiver() {
        if (receiverOn) {
            try {
                unregisterReceiver(screenRx);
            } catch (Exception ignored) {
            }
            receiverOn = false;
        }
    }

    /** فقط اگر فهرست برنامه‌ها عوض شده باشد نوتیفیکیشن دوباره ساخته می‌شود. */
    private void update() {
        List<String> apps = readApps(this, isAutoMode(this));
        String k = key(apps);
        if (k.equals(lastKey)) return;
        lastKey = k;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, build(this, apps));
        syncOverlay(apps);
    }

    private static String key(List<String> apps) {
        if (apps == null) return "-";
        StringBuilder sb = new StringBuilder("+");
        for (String s : apps) sb.append(s).append('|');
        return sb.toString();
    }

    static void start(Context c) {
        Intent i = new Intent(c, SwitcherService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    static void stop(Context c) {
        c.stopService(new Intent(c, SwitcherService.class));
    }

    // ---------- برنامه‌های باز ----------

    static String viewMode(Context c) {
        return c.getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_VIEW, "auto");
    }

    static boolean isAppsMode(Context c) {
        return "apps".equals(viewMode(c));
    }

    static boolean isAutoMode(Context c) {
        return "auto".equals(viewMode(c));
    }

    /** حالت‌های «apps» و «auto» به اجازه‌ی دسترسی به مصرف برنامه‌ها نیاز دارند. */
    static boolean usesUsage(Context c) {
        return !"two".equals(viewMode(c));
    }

    /** اجازه‌ی «دسترسی به مصرف برنامه‌ها» (Usage access) که کاربر باید دستی بدهد. */
    static boolean hasUsageAccess(Context c) {
        try {
            AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            int m = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(), c.getPackageName());
            if (m == AppOpsManager.MODE_DEFAULT) {
                return c.checkCallingOrSelfPermission("android.permission.PACKAGE_USAGE_STATS")
                        == PackageManager.PERMISSION_GRANTED;
            }
            return m == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    static Set<String> launchablePackages(Context c) {
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Set<String> out = new HashSet<>();
        for (ResolveInfo ri : c.getPackageManager().queryIntentActivities(main, 0)) {
            out.add(ri.activityInfo.packageName);
        }
        out.remove(c.getPackageName());
        return out;
    }

    static Set<String> homePackages(Context c) {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        Set<String> out = new HashSet<>();
        for (ResolveInfo ri : c.getPackageManager().queryIntentActivities(home, 0)) {
            out.add(ri.activityInfo.packageName);
        }
        return out;
    }

    static boolean isWebApk(String pkg) {
        return pkg != null && pkg.startsWith(WEBAPK_PREFIX);
    }

    /**
     * برنامه‌ای که می‌شود به آن جابه‌جا شد: برنامه‌ی لانچری، یا میانبر وب (WebAPK) و هر بسته‌ی دیگری
     * که intent لانچر دارد. میانبرهای وب همیشه در فهرست لانچر نیستند، برای همین فقط به آن فهرست
     * تکیه نمی‌کنیم.
     */
    private static boolean switchable(Context c, String pkg, Set<String> launchable, Set<String> home) {
        if (pkg == null || pkg.equals(c.getPackageName()) || home.contains(pkg)) return false;
        if (launchable.contains(pkg) || isWebApk(pkg)) return true;
        return c.getPackageManager().getLaunchIntentForPackage(pkg) != null;
    }

    /**
     * حالت عادی (auto=false): آخرین برنامه‌هایی که جلو آمده‌اند (جدیدترین اول)، بدون این برنامه،
     * ادوبی، صفحه‌ی اصلی و برنامه‌ای که همین الان روی صفحه است.
     * حالت خودکار (auto=true): فقط یک برنامه، همان «برنامه‌ی آزمون» = جدیدترین برنامه‌ای که
     * این برنامه، ادوبی یا صفحه‌ی اصلی نیست (برنامه‌ی روی صفحه هم حساب می‌شود). میانبرهای وب
     * (WebAPK) هم برنامه حساب می‌شوند.
     * اگر اجازه‌ی دسترسی نباشد null برمی‌گرداند.
     */
    static List<String> readApps(Context c, boolean auto) {
        if (!hasUsageAccess(c)) return null;
        try {
            UsageStatsManager um = (UsageStatsManager) c.getSystemService("usagestats");
            if (um == null) return null;
            SharedPreferences sp = c.getSharedPreferences(PREFS, MODE_PRIVATE);
            long now = System.currentTimeMillis();
            long since = Math.max(now - LOOKBACK_MS, sp.getLong(KEY_CLEARED, 0));
            UsageEvents ev = um.queryEvents(since, now);
            if (ev == null) return null;

            Map<String, Long> last = new HashMap<>();
            String top = null;
            UsageEvents.Event e = new UsageEvents.Event();
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    String pkg = e.getPackageName();
                    last.put(pkg, e.getTimeStamp());
                    String cls = e.getClassName();
                    if (cls != null) LAST_CLASS.put(pkg, cls);
                    top = pkg;
                }
            }

            Set<String> launchable = launchablePackages(c);
            Set<String> home = homePackages(c);
            String ans = sp.getString(KEY_ANS, null);
            // میانبر وب (PWA) داخل کروم اجرا می‌شود و سیستم آن را «کروم» گزارش می‌کند؛
            // اگر PWA بوک‌یار مشخص باشد، هر جا کروم بود همان PWA حساب می‌شود.
            String pwa = pwaPackage(c);
            String topMapped = (pwa != null && isChrome(top)) ? pwa : top;

            List<Map.Entry<String, Long>> sorted = new ArrayList<>(last.entrySet());
            Collections.sort(sorted, (x, y) -> Long.compare(y.getValue(), x.getValue()));
            int max = auto ? 1 : MAX_APPS;
            List<String> out = new ArrayList<>();
            for (Map.Entry<String, Long> en : sorted) {
                String pkg = en.getKey();
                if (pwa != null && isChrome(pkg)) pkg = pwa;
                if (out.contains(pkg)) continue;
                if (!switchable(c, pkg, launchable, home)) continue;
                if (pkg.equals(ans)) continue;
                if (auto && pkg.startsWith("com.adobe.")) continue;
                if (!auto && pkg.equals(topMapped)) continue;
                out.add(pkg);
                if (out.size() >= max) break;
            }

            if (auto) {
                String saved = sp.getString(KEY_AUTO_LAST, null);
                if (pwa != null && isChrome(saved)) saved = pwa; // ذخیره‌ی قدیمی کروم = همان PWA
                if (!out.isEmpty()) {
                    if (!out.get(0).equals(saved)) {
                        sp.edit().putString(KEY_AUTO_LAST, out.get(0)).apply();
                    }
                } else if (saved != null && !saved.equals(ans) && !saved.startsWith("com.adobe.")
                        && switchable(c, saved, launchable, home)) {
                    out.add(saved); // مثلاً بعد از «بستن همه» یا وقتی فهرست رویدادها خالی است
                }
            }
            return out;
        } catch (Exception ex) {
            return null;
        }
    }

    // ---------- نوتیفیکیشن ----------

    /** FLAG_IMMUTABLE فقط از اندروید ۶ به بعد وجود دارد. */
    private static int imm() {
        return Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
    }

    private static Notification build(Context c, List<String> apps) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, MODE_PRIVATE);
        boolean hidden = "hide".equals(sp.getString(KEY_MODE, "show"));
        boolean appsLayout = apps != null && isAppsMode(c);

        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            NotificationChannel show = new NotificationChannel(
                    CHANNEL_SHOW, "نمایش همیشگی", NotificationManager.IMPORTANCE_LOW);
            show.setShowBadge(false);
            NotificationChannel hide = new NotificationChannel(
                    CHANNEL_HIDE, "مخفی (فقط با کشیدن صفحه)", NotificationManager.IMPORTANCE_MIN);
            hide.setShowBadge(false);
            nm.createNotificationChannel(show);
            nm.createNotificationChannel(hide);
        }

        // اندروید ۵ و ۶ (تبلت SM-T285): PRIORITY_MIN آیکون نوار بالا را نشان نمی‌دهد،
        // ولی نوتیفیکیشن داخل پرده‌ی اعلان‌ها می‌ماند. PRIORITY_DEFAULT بدون صدا و بدون پاپ‌آپ است.
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(c, hidden ? CHANNEL_HIDE : CHANNEL_SHOW)
                : new Notification.Builder(c).setPriority(
                        hidden ? Notification.PRIORITY_MIN : Notification.PRIORITY_DEFAULT);

        RemoteViews rv = appsLayout ? appsViews(c, apps)
                : twoViews(c, apps != null && isAutoMode(c) ? apps : null);

        b.setSmallIcon(R.drawable.ic_stat_swap)
                .setContentTitle("جابه‌جایی سریع")
                .setContentText(appsLayout ? "برنامه‌های باز" : "بوک‌یار ⇄ ادوبی")
                .setContent(rv)
                .setOngoing(true)
                .setShowWhen(false)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(PendingIntent.getActivity(c, 10,
                        new Intent(c, MainActivity.class),
                        imm() | PendingIntent.FLAG_UPDATE_CURRENT));

        // اگر کاربر نوتیفیکیشن را کنار زد (اندروید ۱۴ اجازه می‌دهد)، دوباره نشان داده شود
        Intent again = new Intent(c, SwitcherService.class);
        int fl = imm() | PendingIntent.FLAG_UPDATE_CURRENT;
        b.setDeleteIntent(Build.VERSION.SDK_INT >= 26
                ? PendingIntent.getForegroundService(c, 11, again, fl)
                : PendingIntent.getService(c, 11, again, fl));

        if (Build.VERSION.SDK_INT >= 31) {
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return b.build();
    }

    /** Intent باز کردن یک برنامه؛ اگر intent لانچر نداشت (مثل بعضی میانبرهای وب) آخرین صفحه‌ی دیده‌شده‌اش. */
    private static Intent launchIntent(Context c, String pkg) {
        Intent li = c.getPackageManager().getLaunchIntentForPackage(pkg);
        if (li == null && isWebApk(pkg)) {
            // میانبر وب بدون آیکون لانچر: لینک بوک‌یار را مستقیم به خود همان میانبر می‌دهیم
            String url = c.getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_URL, DEFAULT_URL);
            li = new Intent(Intent.ACTION_VIEW, Uri.parse(normalizeUrl(url)));
            li.setPackage(pkg);
        }
        if (li == null) {
            String cls = LAST_CLASS.get(pkg);
            if (cls != null) {
                li = new Intent(Intent.ACTION_MAIN);
                li.setClassName(pkg, cls);
            }
        }
        if (li != null) li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return li;
    }

    private static PendingIntent appPi(Context c, int req, String pkg) {
        Intent li = launchIntent(c, pkg);
        if (li == null) return null;
        return PendingIntent.getActivity(c, req, li, imm() | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** نام و کار یک دکمه. */
    private static class Target {
        PendingIntent pi;
        String label;
    }

    /**
     * دکمه‌ی بوک‌یار. در حالت خودکار به برنامه‌ی شناسایی‌شده (auto) می‌رود و نامش روی دکمه می‌آید؛
     * اگر چیزی شناسایی نشده بود، همان برنامه‌ی انتخابی در تنظیمات.
     */
    private static Target examTarget(Context c, List<String> auto) {
        Target t = new Target();
        t.label = "بوک‌یار";
        if (auto != null && !auto.isEmpty()) {
            String pkg = auto.get(0);
            PendingIntent pi = appPi(c, 1, pkg);
            if (pi != null) {
                t.pi = pi;
                String lab = labelOf(c.getPackageManager(), pkg);
                t.label = "بوک‌یار".equals(lab) ? lab : "بوک‌یار (" + lab + ")";
            }
        }
        if (t.pi == null) t.pi = launchPi(c, 1, KEY_EXAM);
        return t;
    }

    /** دو دکمه‌ی بزرگ که همیشه دیده می‌شوند (حتی وقتی نوتیفیکیشن جمع است). */
    private static RemoteViews twoViews(Context c, List<String> auto) {
        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.notif_switcher);
        Target t = examTarget(c, auto);
        rv.setTextViewText(R.id.btn_exam, t.label);
        rv.setOnClickPendingIntent(R.id.btn_exam, t.pi);
        rv.setOnClickPendingIntent(R.id.btn_answer, launchPi(c, 2, KEY_ANS));
        return rv;
    }

    /** تا ۴ دکمه با نام آخرین برنامه‌های باز. */
    private static RemoteViews appsViews(Context c, List<String> apps) {
        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.notif_apps);
        PackageManager pm = c.getPackageManager();
        for (int i = 0; i < APP_SLOTS.length; i++) {
            int id = APP_SLOTS[i];
            if (i < apps.size()) {
                String pkg = apps.get(i);
                rv.setViewVisibility(id, View.VISIBLE);
                rv.setTextViewText(id, labelOf(pm, pkg));
                PendingIntent pi = appPi(c, 20 + i, pkg);
                if (pi != null) rv.setOnClickPendingIntent(id, pi);
            } else if (i == 0) {
                rv.setViewVisibility(id, View.VISIBLE);
                rv.setTextViewText(id, "برنامه‌ی باز دیگری نیست");
            } else {
                rv.setViewVisibility(id, View.GONE);
            }
        }
        return rv;
    }

    private static String labelOf(PackageManager pm, String pkg) {
        try {
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) {
            return pkg;
        }
    }

    // ---------- نوار شناور بالای صفحه ----------

    /** اجازه‌ی «نمایش روی برنامه‌های دیگر» (از اندروید ۶ باید کاربر دستی بدهد). */
    static boolean canOverlay(Context c) {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(c);
    }

    /** رنگ انتخاب‌شده‌ی نوشته‌ی دکمه‌ها. */
    private int chipText() {
        int i = getSharedPreferences(PREFS, MODE_PRIVATE).getInt(KEY_TXT, 0);
        return TXT_COLORS[clamp(i, 0, TXT_COLORS.length - 1)];
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** نوار را (اگر خواسته شده و اجازه هست) نشان می‌دهد و دکمه‌هایش را به‌روز می‌کند، وگرنه برمی‌دارد. */
    private void syncOverlay(List<String> apps) {
        lastApps = apps;
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!sp.getBoolean(KEY_OVERLAY, false) || !canOverlay(this)) {
            removeOverlay();
            return;
        }
        try {
            if (bar == null) createOverlay();
            fillOverlay(apps);
        } catch (Exception ex) {
            removeOverlay();
        }
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private DisplayMetrics metrics() {
        return getResources().getDisplayMetrics();
    }

    /** اندازه‌ها بر پایه‌ی ضلع کوتاه‌ترِ صفحه‌اند تا در هر تبلت/گوشی و هر جهتی متناسب باشند. */
    private int shortSide() {
        DisplayMetrics m = metrics();
        return Math.min(m.widthPixels, m.heightPixels);
    }

    private int chipH() {
        return clamp(Math.round(shortSide() * 0.062f), dp(34), dp(50));
    }

    private int miniPx() {
        return clamp(Math.round(shortSide() * 0.058f), dp(30), dp(42));
    }

    private int fullW() {
        return Math.min(metrics().widthPixels, Math.round(shortSide() * 0.94f));
    }

    private int statusBarH() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
    }

    private boolean isMini() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_MINI, false);
    }

    private int barW(boolean mini) {
        return mini ? miniPx() + 2 * dp(4) : fullW();
    }

    private int barH(boolean mini) {
        return (mini ? miniPx() : chipH()) + 2 * dp(4);
    }

    /** جای نوار به‌صورت کسری از صفحه ذخیره می‌شود تا با چرخش صفحه هم درست بماند. */
    private int[] posFromPrefs(boolean mini) {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        String k = mini ? "m" : "f";
        float fx = sp.getFloat("posx_" + k, mini ? 1f : 0.5f);
        float fy = sp.getFloat("posy_" + k, mini ? 0.02f : 0f);
        DisplayMetrics m = metrics();
        int minY = statusBarH();
        int maxX = Math.max(0, m.widthPixels - barW(mini));
        int maxY = Math.max(minY, m.heightPixels - barH(mini));
        return new int[]{Math.round(fx * maxX), minY + Math.round(fy * (maxY - minY))};
    }

    private void savePos(boolean mini, int x, int y) {
        DisplayMetrics m = metrics();
        int minY = statusBarH();
        int maxX = Math.max(1, m.widthPixels - barW(mini));
        int maxY = Math.max(minY + 1, m.heightPixels - barH(mini));
        float fx = Math.max(0f, Math.min(1f, x / (float) maxX));
        float fy = Math.max(0f, Math.min(1f, (y - minY) / (float) (maxY - minY)));
        String k = mini ? "m" : "f";
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putFloat("posx_" + k, fx).putFloat("posy_" + k, fy).apply();
    }

    /** نوار قابل‌جابه‌جایی: کشیدن از هر جای آن (دکمه‌ها هم) آن را جابه‌جا می‌کند، لمس کوتاه دکمه را می‌زند. */
    private class DragBar extends LinearLayout {
        private final int slop = ViewConfiguration.get(SwitcherService.this).getScaledTouchSlop();
        private float downX, downY;
        private int startX, startY;

        DragBar(Context c) {
            super(c);
        }

        private void begin(MotionEvent e) {
            downX = e.getRawX();
            downY = e.getRawY();
            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) getLayoutParams();
            startX = lp.x;
            startY = lp.y;
            barDragging = false;
        }

        private void checkSlop(MotionEvent e) {
            if (!barDragging && (Math.abs(e.getRawX() - downX) > slop
                    || Math.abs(e.getRawY() - downY) > slop)) {
                barDragging = true;
            }
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent e) {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                begin(e);
            } else if (a == MotionEvent.ACTION_MOVE) {
                checkSlop(e);
            }
            return barDragging;
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                begin(e);
            } else if (a == MotionEvent.ACTION_MOVE) {
                checkSlop(e);
                if (barDragging && barAttached) {
                    DisplayMetrics m = metrics();
                    int minY = statusBarH();
                    int maxX = Math.max(0, m.widthPixels - getWidth());
                    int maxY = Math.max(minY, m.heightPixels - getHeight());
                    WindowManager.LayoutParams lp = (WindowManager.LayoutParams) getLayoutParams();
                    lp.x = clamp(Math.round(startX + e.getRawX() - downX), 0, maxX);
                    lp.y = clamp(Math.round(startY + e.getRawY() - downY), minY, maxY);
                    wm.updateViewLayout(this, lp);
                }
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                if (barDragging && barAttached) {
                    WindowManager.LayoutParams lp = (WindowManager.LayoutParams) getLayoutParams();
                    savePos(isMini(), lp.x, lp.y);
                }
                barDragging = false;
            }
            return true;
        }
    }

    private void createOverlay() {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        bar = new DragBar(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        barBg = new GradientDrawable();
        barBg.setColor(COL_BAR);
        barBg.setCornerRadius(dp(14));
        bar.setBackground(barBg);

        row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        bar.addView(row, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        miniBtn = new TextView(this);
        miniBtn.setOnClickListener(v -> {
            SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
            sp.edit().putBoolean(KEY_MINI, !sp.getBoolean(KEY_MINI, false)).apply();
            applyMini();
        });
        bar.addView(miniBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));
    }

    private void fillOverlay(List<String> apps) {
        row.removeAllViews();
        PackageManager pm = getPackageManager();
        boolean appsLayout = apps != null && isAppsMode(this);
        if (appsLayout) {
            if (apps.isEmpty()) addChip("برنامه‌ی باز دیگری نیست", COL_NEUTRAL, null);
            for (int i = 0; i < apps.size() && i < MAX_APPS; i++) {
                String pkg = apps.get(i);
                addChip(labelOf(pm, pkg), COL_EXAM, appPi(this, 20 + i, pkg));
            }
        } else {
            Target t = examTarget(this, apps != null && isAutoMode(this) ? apps : null);
            addChip(t.label, COL_EXAM, t.pi);
            addChip(getString(R.string.btn_answer), COL_ANS, launchPi(this, 2, KEY_ANS));
        }
        applyMini();
    }

    private void addChip(String label, int color, final PendingIntent pi) {
        int h = chipH();
        TextView t = new TextView(this);
        t.setText(label);
        t.setTypeface(t.getTypeface(), Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(dp(8), 0, dp(8), 0);
        styleChip(t, color, chipText(), h * 0.38f, dp(10));
        if (pi != null) {
            t.setOnClickListener(v -> {
                try {
                    pi.send();
                } catch (PendingIntent.CanceledException ignored) {
                }
            });
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, h, 1f);
        lp.setMargins(dp(3), 0, dp(3), 0);
        row.addView(t, lp);
    }

    private void styleChip(TextView t, int bg, int fg, float textPx, float radius) {
        t.setTextColor(fg);
        // هاله‌ی تیره‌ی خیلی کم‌رنگ: روی صفحه‌ی سفید نوشته را جدا می‌کند، روی صفحه‌ی تیره دیده نمی‌شود
        t.setShadowLayer(dp(2), 0, 0, 0x59000000);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, textPx);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setColor(bg);
        g.setCornerRadius(radius);
        t.setBackground(g);
    }

    private WindowManager.LayoutParams overlayParams(boolean mini) {
        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                mini ? WindowManager.LayoutParams.WRAP_CONTENT : fullW(),
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                // کلیدهای صفحه‌کلید و لمس بقیه‌ی صفحه به برنامه‌ی زیرین می‌رسد؛ فقط خود نوار لمس می‌شود
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        int[] pos = posFromPrefs(mini);
        lp.x = pos[0];
        lp.y = pos[1];
        // کوچک‌شده کم‌رنگ‌تر است تا حواس را پرت نکند
        lp.alpha = mini ? 0.55f : 0.85f;
        return lp;
    }

    /** حالت کوچک/بزرگ را اعمال می‌کند؛ بار اول نوار را با حرکت از بالا وارد صفحه می‌کند. */
    private void applyMini() {
        boolean m = isMini();
        int pad = dp(4);
        bar.setPadding(pad, pad, pad, pad);
        row.setVisibility(m ? View.GONE : View.VISIBLE);
        barBg.setColor(m ? 0x00000000 : COL_BAR);

        int mp = m ? miniPx() : chipH();
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(mp, mp);
        mlp.setMargins(m ? 0 : dp(3), 0, m ? 0 : dp(3), 0);
        miniBtn.setLayoutParams(mlp);
        miniBtn.setText(m ? "⇄" : "–");
        // پشت دکمه نامرئی است و فقط نوشته‌ی خاکستری دیده می‌شود (هم «–» هم «⇄»)
        styleChip(miniBtn, m ? COL_MINI_SMALL : COL_NEUTRAL, chipText(),
                mp * (m ? 0.48f : 0.5f), m ? mp / 2f : dp(10));

        WindowManager.LayoutParams lp = overlayParams(m);
        if (barAttached) {
            if (!barDragging) wm.updateViewLayout(bar, lp);
        } else {
            bar.setTranslationY(-dp(64));
            wm.addView(bar, lp);
            barAttached = true;
            bar.animate().translationY(0).setDuration(250).start();
        }
    }

    private void removeOverlay() {
        if (bar != null) {
            try {
                if (barAttached) wm.removeView(bar);
            } catch (Exception ignored) {
            }
        }
        bar = null;
        row = null;
        miniBtn = null;
        barBg = null;
        barAttached = false;
        barDragging = false;
    }

    // ---------- باز کردن برنامه ----------

    // ---------- میانبر وب (PWA / WebAPK) ----------

    private static String pwaCacheKey = null;
    private static String pwaCacheVal = null;
    private static long pwaCacheAt = 0;

    static void resetPwaCache() {
        pwaCacheKey = null;
    }

    static boolean isInstalled(Context c, String pkg) {
        try {
            c.getPackageManager().getApplicationInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** همه‌ی میانبرهای وبِ نصب‌شده از کروم (هر کدام یک بسته‌ی org.chromium.webapk.*). */
    static List<String> webApks(Context c) {
        List<String> out = new ArrayList<>();
        try {
            for (ApplicationInfo ai : c.getPackageManager().getInstalledApplications(0)) {
                if (isWebApk(ai.packageName)) out.add(ai.packageName);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** آیا نشانی‌هایی که خود میانبر وب در خودش دارد (آدرس شروع، دامنه، مانیفست) با میزبان و پورت لینک بوک‌یار یکی است؟ */
    private static boolean webApkMatches(Context c, String pkg, String host, int port) {
        try {
            ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg, PackageManager.GET_META_DATA);
            if (ai.metaData == null) return false;
            for (String k : ai.metaData.keySet()) {
                Object v = ai.metaData.get(k);
                if (v instanceof String && ((String) v).startsWith("http")) {
                    Uri u = Uri.parse((String) v);
                    if (host.equalsIgnoreCase(u.getHost()) && u.getPort() == port) return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private static String autoPwa(Context c, String url) {
        Uri u = Uri.parse(normalizeUrl(url));
        String host = u.getHost();
        if (host == null) return null;
        String found = null;
        for (String pkg : webApks(c)) {
            if (webApkMatches(c, pkg, host, u.getPort())) {
                if (found != null) return null; // چند میانبر هم‌آدرس‌اند؛ کاربر باید دستی انتخاب کند
                found = pkg;
            }
        }
        return found;
    }

    /**
     * میانبر وب (PWA) بوک‌یار: انتخاب دستی کاربر، وگرنه تنها میانبر وبی که آدرسش با لینک بوک‌یار یکی است.
     * اگر کاربر «هیچ» را انتخاب کرده یا چیزی پیدا نشود null برمی‌گرداند (یعنی خود کروم).
     */
    static String pwaPackage(Context c) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, MODE_PRIVATE);
        String chosen = sp.getString(KEY_PWA, null);
        String url = sp.getString(KEY_URL, DEFAULT_URL);
        long now = System.currentTimeMillis();
        String ck = chosen + "|" + url;
        if (ck.equals(pwaCacheKey) && now - pwaCacheAt < 20000) return pwaCacheVal;
        String res;
        if ("none".equals(chosen)) {
            res = null;
        } else if (chosen != null && isInstalled(c, chosen)) {
            res = chosen;
        } else {
            res = autoPwa(c, url);
        }
        pwaCacheKey = ck;
        pwaCacheVal = res;
        pwaCacheAt = now;
        return res;
    }

    /** برای عیب‌یابی: آخرین صفحه‌هایی که سیستم جلو آورده (بسته + نام صفحه)، جدیدترین اول. */
    static List<String> recentForeground(Context c, int max) {
        List<String> out = new ArrayList<>();
        if (!hasUsageAccess(c)) return out;
        try {
            UsageStatsManager um = (UsageStatsManager) c.getSystemService("usagestats");
            if (um == null) return out;
            long now = System.currentTimeMillis();
            UsageEvents ev = um.queryEvents(now - 30L * 60 * 1000, now);
            if (ev == null) return out;
            List<String> all = new ArrayList<>();
            UsageEvents.Event e = new UsageEvents.Event();
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    String cls = e.getClassName();
                    String shortCls = cls == null ? "" : cls.substring(cls.lastIndexOf('.') + 1);
                    all.add(e.getPackageName() + "  ›  " + shortCls);
                }
            }
            for (int i = all.size() - 1; i >= 0 && out.size() < max; i--) out.add(all.get(i));
        } catch (Exception ignored) {
        }
        return out;
    }

    static boolean isChrome(String pkg) {
        return pkg != null && (pkg.equals("com.android.chrome") || pkg.startsWith("com.chrome."));
    }

    static String normalizeUrl(String u) {
        u = u == null ? "" : u.trim();
        if (u.isEmpty()) return DEFAULT_URL;
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "http://" + u;
        int host = u.indexOf("://") + 3;
        if (u.indexOf('/', host) < 0) u = u + "/";
        return u;
    }

    /**
     * دکمه‌ی بوک‌یار با کروم:
     *  - حالت لینک: دقیقاً مثل آیکون شورتکات، لینک را به کروم می‌دهد؛ اگر تبی با همین لینک باز باشد
     *    همان جلو می‌آید، وگرنه تب جدید باز می‌شود (تب‌های دیگر دست نمی‌خورند).
     *  - حالت عادی: فقط intent لانچر؛ برنامه با همان صفحه‌ای که رها کردی جلو می‌آید.
     * برای بقیه‌ی برنامه‌ها فقط NEW_TASK گذاشته می‌شود (نه CLEAR_TOP و نه RESET_TASK_IF_NEEDED).
     */
    private static PendingIntent launchPi(Context c, int req, String key) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, MODE_PRIVATE);
        String pkg = sp.getString(key, null);
        if (KEY_EXAM.equals(key) && isChrome(pkg)) {
            String pwa = pwaPackage(c); // به‌جای کروم، میانبر وب بوک‌یار
            if (pwa != null) pkg = pwa;
        }
        Intent li = null;
        if (pkg != null) {
            if (KEY_EXAM.equals(key) && isChrome(pkg) && sp.getBoolean(KEY_LINK, false)) {
                li = new Intent(Intent.ACTION_VIEW,
                        Uri.parse(normalizeUrl(sp.getString(KEY_URL, DEFAULT_URL))));
                li.setPackage(pkg);
                li.putExtra(EXTRA_REUSE_TAB, true);
            } else {
                li = launchIntent(c, pkg);
            }
        }
        if (li == null) {
            li = new Intent(c, MainActivity.class);
        }
        li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(c, req, li,
                imm() | PendingIntent.FLAG_UPDATE_CURRENT);
    }
}
