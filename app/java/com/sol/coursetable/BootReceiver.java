package com.sol.coursetable;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机或应用更新后重新登记上课提醒。 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) {
            UpdateInstaller.cleanCache(context);
        }
        Prefs prefs = new Prefs(context);
        ReminderScheduler.sync(context, prefs, ReminderScheduler.loadCourses(prefs));
    }
}
