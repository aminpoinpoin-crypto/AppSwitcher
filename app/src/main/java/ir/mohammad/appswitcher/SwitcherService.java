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
import android.view.View;
import android.widget.RemoteViews;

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

    private final Handler handler = new Handler(Looper.getMainLooper());
    private String lastKey = null;
    private boolean receiverOn = false;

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
    public void onDestroy() {
        handler.removeCallbacks(tick);
        stopReceiver();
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

    /**
     * حالت عادی (auto=false): آخرین برنامه‌هایی که جلو آمده‌اند (جدیدترین اول)، بدون این برنامه،
     * ادوبی، صفحه‌ی اصلی و برنامه‌ای که همین الان روی صفحه است.
     * حالت خودکار (auto=true): فقط یک برنامه، همان «برنامه‌ی آزمون» = جدیدترین برنامه‌ای که
     * این برنامه، ادوبی یا صفحه‌ی اصلی نیست (برنامه‌ی روی صفحه هم حساب می‌شود).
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
                    last.put(e.getPackageName(), e.getTimeStamp());
                    top = e.getPackageName();
                }
            }

            Set<String> ok = launchablePackages(c);
            ok.removeAll(homePackages(c));
            ok.remove(sp.getString(KEY_ANS, null));
            if (auto) {
                Set<String> adobes = new HashSet<>();
                for (String p : ok) {
                    if (p.startsWith("com.adobe.")) adobes.add(p);
                }
                ok.removeAll(adobes);
            }

            List<Map.Entry<String, Long>> sorted = new ArrayList<>(last.entrySet());
            Collections.sort(sorted, (a, b) -> Long.compare(b.getValue(), a.getValue()));
            int max = auto ? 1 : MAX_APPS;
            List<String> out = new ArrayList<>();
            for (Map.Entry<String, Long> en : sorted) {
                String pkg = en.getKey();
                if (!ok.contains(pkg)) continue;
                if (!auto && pkg.equals(top)) continue;
                out.add(pkg);
                if (out.size() >= max) break;
            }

            if (auto) {
                String saved = sp.getString(KEY_AUTO_LAST, null);
                if (!out.isEmpty()) {
                    if (!out.get(0).equals(saved)) {
                        sp.edit().putString(KEY_AUTO_LAST, out.get(0)).apply();
                    }
                } else if (saved != null && ok.contains(saved)) {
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

    /**
     * دو دکمه‌ی بزرگ که همیشه دیده می‌شوند (حتی وقتی نوتیفیکیشن جمع است).
     * در حالت خودکار، دکمه‌ی بوک‌یار به برنامه‌ی شناسایی‌شده (auto) می‌رود و نامش روی دکمه می‌آید؛
     * اگر چیزی شناسایی نشده بود، همان برنامه‌ی انتخابی در تنظیمات.
     */
    private static RemoteViews twoViews(Context c, List<String> auto) {
        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.notif_switcher);
        PendingIntent examPi = null;
        if (auto != null && !auto.isEmpty()) {
            PackageManager pm = c.getPackageManager();
            String pkg = auto.get(0);
            Intent li = pm.getLaunchIntentForPackage(pkg);
            if (li != null) {
                li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                examPi = PendingIntent.getActivity(c, 1, li,
                        imm() | PendingIntent.FLAG_UPDATE_CURRENT);
                rv.setTextViewText(R.id.btn_exam, "بوک‌یار (" + labelOf(pm, pkg) + ")");
            }
        }
        if (examPi == null) examPi = launchPi(c, 1, KEY_EXAM);
        rv.setOnClickPendingIntent(R.id.btn_exam, examPi);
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
                Intent li = pm.getLaunchIntentForPackage(pkg);
                if (li != null) {
                    li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    rv.setOnClickPendingIntent(id, PendingIntent.getActivity(c, 20 + i, li,
                            imm() | PendingIntent.FLAG_UPDATE_CURRENT));
                }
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

    // ---------- باز کردن برنامه ----------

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
        Intent li = null;
        if (pkg != null) {
            if (KEY_EXAM.equals(key) && isChrome(pkg) && sp.getBoolean(KEY_LINK, false)) {
                li = new Intent(Intent.ACTION_VIEW,
                        Uri.parse(normalizeUrl(sp.getString(KEY_URL, DEFAULT_URL))));
                li.setPackage(pkg);
                li.putExtra(EXTRA_REUSE_TAB, true);
            } else {
                li = c.getPackageManager().getLaunchIntentForPackage(pkg);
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
