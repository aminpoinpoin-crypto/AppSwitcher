package ir.mohammad.appswitcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        SharedPreferences sp = c.getSharedPreferences(SwitcherService.PREFS, Context.MODE_PRIVATE);
        boolean ready = sp.getBoolean(SwitcherService.KEY_ON, true)
                && sp.getString(SwitcherService.KEY_EXAM, null) != null
                && sp.getString(SwitcherService.KEY_ANS, null) != null;
        if (ready) {
            try {
                SwitcherService.start(c);
            } catch (Exception ignored) {
            }
        }
    }
}
