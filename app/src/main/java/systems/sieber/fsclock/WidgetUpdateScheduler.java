package systems.sieber.fsclock;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;

/** Minute-aligned, one-shot alarms shared by both bitmap clock widgets. */
final class WidgetUpdateScheduler {
    private WidgetUpdateScheduler() {}

    static void schedule(Context context, PendingIntent update) {
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        long now = System.currentTimeMillis();
        long nextMinute = now - now % 60_000L + 60_000L;
        // Repeating alarms are inexact from API 19 onward. RTC deliberately does not
        // wake a sleeping device: the pending update can run when it wakes again.
        if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT && canScheduleExact(alarms)) {
            try {
                if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    // Plain setExact() alarms are held back in (light) doze, which some
                    // devices enter while a widget is still visible, e.g. on the lock
                    // or cover screen. RTC still does not wake a sleeping CPU.
                    alarms.setExactAndAllowWhileIdle(AlarmManager.RTC, nextMinute, update);
                } else {
                    alarms.setExact(AlarmManager.RTC, nextMinute, update);
                }
                return;
            } catch(SecurityException ignored) {
                // Access may have been revoked between the check and scheduling.
            }
        }
        // Pre-KitKat set() is exact; newer devices without access use best effort.
        alarms.set(AlarmManager.RTC, nextMinute, update);
    }

    static void cancel(Context context, PendingIntent update) {
        ((AlarmManager) context.getSystemService(Context.ALARM_SERVICE)).cancel(update);
    }

    private static boolean canScheduleExact(AlarmManager alarms) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms();
    }

    /**
     * Re-arms the update alarms of all placed widgets. Alarms are lost when the app is
     * force-stopped or put to "deep sleep" by vendor battery savers; any later start of
     * the app process repairs the chain this way.
     */
    static void rescheduleAll(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        if(manager == null) return; // devices without widget support
        if(hasWidgets(context, manager, FsClockWidgetDigitalProvider.class)) {
            FsClockWidgetDigitalProvider.scheduleUpdates(context);
        }
        if(hasWidgets(context, manager, FsClockWidgetAnalogProvider.class)) {
            FsClockWidgetAnalogProvider.scheduleUpdates(context);
        }
    }

    /** Redraws all placed widgets immediately and re-arms their update alarms. */
    static void refreshAll(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        if(manager == null) return;
        int[] digitalIds = manager.getAppWidgetIds(new ComponentName(context, FsClockWidgetDigitalProvider.class));
        if(digitalIds.length > 0) {
            FsClockWidgetDigitalProvider.scheduleUpdates(context);
            FsClockWidgetDigitalProvider.updateAllWidgets(context, manager, digitalIds);
        }
        int[] analogIds = manager.getAppWidgetIds(new ComponentName(context, FsClockWidgetAnalogProvider.class));
        if(analogIds.length > 0) {
            FsClockWidgetAnalogProvider.scheduleUpdates(context);
            FsClockWidgetAnalogProvider.updateAllWidgets(context, manager, analogIds);
        }
    }

    private static boolean hasWidgets(Context context, AppWidgetManager manager, Class<?> provider) {
        return manager.getAppWidgetIds(new ComponentName(context, provider)).length > 0;
    }

    static boolean isRescheduleAction(String action) {
        return Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    && AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED.equals(action));
    }

    static void configurePermissionButtons(Activity activity) {
        configureExactAlarmButton(activity);
        configureBatteryButton(activity);
    }

    private static void configureBatteryButton(Activity activity) {
        View button = activity.findViewById(R.id.buttonWidgetBattery);
        button.setVisibility(isBatteryOptimized(activity) ? View.VISIBLE : View.GONE);
        button.setOnClickListener(view -> {
            // The app details page links to the battery settings ("Unrestricted") on all
            // vendors, including Samsung, where this also keeps the app out of "sleeping apps".
            // Requesting the exemption directly would need a Play-restricted permission.
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + activity.getPackageName()));
            try {
                activity.startActivity(intent);
            } catch(ActivityNotFoundException ignored) { }
        });
    }

    private static boolean isBatteryOptimized(Context context) {
        if(Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return false;
        PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return pm != null && !pm.isIgnoringBatteryOptimizations(context.getPackageName());
    }

    private static void configureExactAlarmButton(Activity activity) {
        View button = activity.findViewById(R.id.buttonWidgetExactAlarm);
        AlarmManager alarms = (AlarmManager) activity.getSystemService(Context.ALARM_SERVICE);
        button.setVisibility(canScheduleExact(alarms) ? View.GONE : View.VISIBLE);
        button.setOnClickListener(view -> {
            if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Intent intent = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:" + activity.getPackageName()));
                try {
                    activity.startActivity(intent);
                } catch(ActivityNotFoundException ignored) {
                    // Some vendor builds do not expose this settings page.
                }
            }
        });
    }
}
