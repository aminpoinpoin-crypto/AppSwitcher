package ir.mohammad.appswitcher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.widget.RemoteViews;

/** نوتیفیکیشن دائمی با دو دکمه‌ی بزرگ: «بوک‌یار» و «ادوبی». */
public class SwitcherService extends Service {
    static final String PREFS = "p";
    static final String KEY_EXAM = "exam";
    static final String KEY_ANS = "answer";
    static final String KEY_ON = "on";
    static final String KEY_MODE = "mode"; // "show" = همیشه نمایان، "hide" = مخفی تا کشیدن صفحه
    private static final String CHANNEL_SHOW = "switcher_show";
    private static final String CHANNEL_HIDE = "switcher_hide";
    private static final int NOTIF_ID = 1;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification n = build(this);
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, n);
        }
        return START_STICKY;
    }

    static void start(Context c) {
        Intent i = new Intent(c, SwitcherService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    static void stop(Context c) {
        c.stopService(new Intent(c, SwitcherService.class));
    }

    /** FLAG_IMMUTABLE فقط از اندروید ۶ به بعد وجود دارد. */
    private static int imm() {
        return Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
    }

    private static Notification build(Context c) {
        boolean hidden = "hide".equals(
                c.getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_MODE, "show"));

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

        // دو دکمه‌ی بزرگ که همیشه دیده می‌شوند (حتی وقتی نوتیفیکیشن جمع است)
        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.notif_switcher);
        rv.setOnClickPendingIntent(R.id.btn_exam, launchPi(c, 1, KEY_EXAM));
        rv.setOnClickPendingIntent(R.id.btn_answer, launchPi(c, 2, KEY_ANS));

        b.setSmallIcon(R.drawable.ic_stat_swap)
                .setContentTitle("جابه‌جایی سریع")
                .setContentText("بوک‌یار ⇄ ادوبی")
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
     * برنامه‌ی انتخاب‌شده را با intent لانچر باز می‌کند.
     * فقط NEW_TASK گذاشته شده (نه CLEAR_TOP و نه RESET_TASK_IF_NEEDED)، پس اگر برنامه از قبل
     * در پس‌زمینه باز باشد، همان تسک با همان صفحه‌ای که رها کردی جلو می‌آید.
     */
    private static PendingIntent launchPi(Context c, int req, String key) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, MODE_PRIVATE);
        String pkg = sp.getString(key, null);
        Intent li = pkg == null ? null : c.getPackageManager().getLaunchIntentForPackage(pkg);
        if (li == null) {
            li = new Intent(c, MainActivity.class);
        }
        li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(c, req, li,
                imm() | PendingIntent.FLAG_UPDATE_CURRENT);
    }
}
