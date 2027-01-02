/*
 * NightDream
 * Copyright (C) 2025 Stefan Fruhner
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.firebirdberlin.nightdream.services;

import static android.content.Context.NOTIFICATION_SERVICE;

import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

import androidx.annotation.Nullable;

import com.firebirdberlin.nightdream.Config;
import com.firebirdberlin.nightdream.PurchaseManager;
import com.firebirdberlin.nightdream.Settings;
import com.firebirdberlin.nightdream.Utility;
import com.firebirdberlin.nightdream.events.AppEventBus;
import com.firebirdberlin.nightdream.events.OnAlarmStarted;
import com.firebirdberlin.nightdream.events.OnAlarmStopped;
import com.firebirdberlin.nightdream.models.SimpleTime;
import com.firebirdberlin.nightdream.receivers.WakeUpReceiver;

public class AlarmHandlerService extends BroadcastReceiver {
    private static final String TAG = AlarmHandlerService.class.getSimpleName();
    private static volatile SimpleTime activeAlarm;
    private static final String ACTION_AUTO_STOP = "com.firebirdberlin.nightdream.ACTION_AUTO_STOP";
    private static final String ACTION_SKIP_ALARM = "com.firebirdberlin.nightdream.ACTION_SKIP_ALARM";
    private static final String ACTION_STOP_ALARM = "com.firebirdberlin.nightdream.ACTION_STOP_ALARM";
    private static final String ACTION_SNOOZE_ALARM = "com.firebirdberlin.nightdream.ACTION_SNOOZE_ALARM";


    public static boolean alarmIsRunning() {
        return (AlarmWifiService.isWaitingForAlarmNetwork() || AlarmService.isRunning
                || RadioStreamService.streamingMode == RadioStreamService.StreamingMode.ALARM);
    }

    public static void start(Context context) {
        AlarmWifiService.cancelAlarmNetworkWait();
        Settings settings = new Settings(context);
        SimpleTime alarmTime = getCurrentlyActiveAlarm();
        if (alarmTime != null) {
            if (alarmTime.autoStopAtMillis == 0) {
                alarmTime.autoStopAtMillis = System.currentTimeMillis()
                        + Settings.getAlarmAutoStopMillis(context);
            }
            scheduleAutoStop(context, alarmTime.autoStopAtMillis);
        }
        PurchaseManager purchaseManager = PurchaseManager.getInstance(context);

        int radioStationIndex = -1;
        if (purchaseManager.isPurchased(PurchaseManager.ITEM_WEB_RADIO) && alarmTime != null) {
            radioStationIndex = alarmTime.radioStationIndex;
        }
        if (radioStationIndex > -1 && settings.radioStreamActivateWiFi) {
            AlarmWifiService.prepareForAlarm(context);
        }
        boolean hasNetworkConnection = settings.radioStreamRequireWiFi ?
                Utility.hasFastNetworkConnection(context) : Utility.hasNetworkConnection(context);
        Log.d(TAG, "settings.radioStreamRequireWiFi: " + settings.radioStreamRequireWiFi);
        Log.d(TAG, "hasNetworkConnection: " + hasNetworkConnection);
        Log.d(TAG, "radioStationIndex: " + radioStationIndex);
        if (radioStationIndex > -1 && settings.radioStreamActivateWiFi
                && !hasNetworkConnection) {
            AlarmWifiService.runWhenAlarmNetworkAvailable(
                    context,
                    () -> RadioStreamService.start(context, alarmTime),
                    () -> AlarmService.startAlarm(context, alarmTime)
            );
        } else if (radioStationIndex > -1 && hasNetworkConnection) {
            RadioStreamService.start(context, alarmTime);
        } else {
            if (RadioStreamService.streamingMode != RadioStreamService.StreamingMode.INACTIVE) {
                RadioStreamService.stop(context);
            }
            AlarmService.startAlarm(context, alarmTime);
        }

    }

    public static void stop(Context context) {
        AlarmHandlerService.stopAlarm(context, true, false);
    }

    public static void stop(Context context, boolean keepRadio) {
        AlarmHandlerService.stopAlarm(context, true, keepRadio);
    }

    public static void snooze(final Context context) {
        AlarmHandlerService.snoozeAlarm(context);
    }

    public static void autoSnooze(final Context context) {
        snoozeAlarm(context, true);
    }

    private static PendingIntent autoStopIntent(Context context, long deadline, int flags) {
        Intent intent = new Intent(context, AlarmHandlerService.class)
                .setAction(ACTION_AUTO_STOP)
                .putExtra("autoStopAtMillis", deadline);
        return Utility.getImmutableBroadcast(context, 0, intent, flags);
    }

    private static void scheduleAutoStop(Context context, long deadline) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        PendingIntent stop = autoStopIntent(context, deadline, PendingIntent.FLAG_CANCEL_CURRENT);
        try {
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, deadline, stop);
        } catch (SecurityException e) {
            Log.w(TAG, "Exact alarm unavailable for auto stop", e);
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, deadline, stop);
        }
    }

    public static void cancel(Context context) {
        PendingIntent stop = autoStopIntent(context, 0, PendingIntent.FLAG_NO_CREATE);
        if (stop != null) {
            context.getSystemService(AlarmManager.class).cancel(stop);
            stop.cancel();
        }
        AlarmWifiService.cancelAlarmNetworkWait();
        WakeUpReceiver.cancelAlarm(context);
    }

    public static void set(Context context, SimpleTime time) {
        SqliteIntentService.saveTime(context, time);
    }

    public static Intent getStopIntent(Context context) {
        Intent i = new Intent(context, AlarmHandlerService.class);
        i.setAction(ACTION_STOP_ALARM);
        return i;
    }

    public static Intent getSnoozeIntent(Context context) {
        Intent i = new Intent(context, AlarmHandlerService.class);
        i.setAction(ACTION_SNOOZE_ALARM);
        return i;
    }

    public static Intent getSkipIntent(Context context, SimpleTime next) {
        Intent i = new Intent(context, AlarmHandlerService.class);
        i.putExtras(next.toBundle());
        i.setAction(AlarmHandlerService.ACTION_SKIP_ALARM);
        return i;
    }

    @Nullable
    public static SimpleTime getCurrentlyActiveAlarm() {
        return activeAlarm;
    }

    public static void setCurrentlyActiveAlarm(@Nullable SimpleTime alarm) {
        activeAlarm = alarm;
        if (alarm != null) {
            AppEventBus.publish(new OnAlarmStarted(alarm));
        }
    }

    static boolean restoreAlarm(SimpleTime alarm) {
        if (alarm.autoStopAtMillis == 0) return true;
        if (alarm.autoStopAtMillis <= System.currentTimeMillis()) return false;
        if (activeAlarm == null) {
            setCurrentlyActiveAlarm(alarm);
        }
        return true;
    }

    private static void stopAlarm(Context context) {
        stopAlarm(context, true, false);
    }

    public static void stopAlarm(Context context, boolean reschedule) {
        stopAlarm(context, reschedule, false);
    }

    private static void stopAlarm(Context context, boolean reschedule, boolean keepRadio) {
        boolean isRunning = alarmIsRunning();
        if (isRunning) {
            AlarmService.stop(context);
        }

        if (RadioStreamService.streamingMode == RadioStreamService.StreamingMode.ALARM) {
            if (keepRadio) {
                AlarmWifiService.transferAlarmToManualRadio(context);
                RadioStreamService.switchToRadioMode(context);
            } else {
                RadioStreamService.stop(context);
            }
        }

        AlarmWifiService.restoreAfterAlarm(context);

        AlarmHandlerService.cancel(context);

        if (isRunning) {
            NotificationManager notificationManager =
                    (NotificationManager) context.getSystemService(NOTIFICATION_SERVICE);
            notificationManager.cancel(Config.NOTIFICATION_ID_DISMISS_ALARMS);
        }

        AlarmNotificationService.cancelNotification(context);

        if (reschedule) {
            SqliteIntentService.scheduleAlarm(context);
        }

        AppEventBus.publish(new OnAlarmStopped());
    }

    public static void skipAlarm(Context context, SimpleTime time) {
        SqliteIntentService.skipAlarm(context, time);
    }

    public static void snoozeAlarm(Context context) {
        snoozeAlarm(context, false);
    }

    public static void snoozeAlarm(Context context, boolean isAutoSnooze) {
        SimpleTime currentAlarm = getCurrentlyActiveAlarm();
        if (isAutoSnooze && currentAlarm == null) return;
        long now = System.currentTimeMillis();
        long next = now + Settings.getSnoozeTimeMillis(context);
        long deadline = isAutoSnooze
                ? currentAlarm.autoStopAtMillis : now + Settings.getAlarmAutoStopMillis(context);
        if (isAutoSnooze && next >= deadline) {
            stopAlarm(context);
            return;
        }

        stopAlarm(context, false);
        SimpleTime time = new SimpleTime(next);
        // Honour an explicit snooze even if its pause spans the entire timeout.
        time.autoStopAtMillis = next < deadline ? deadline : 0;
        time.isActive = true;
        time.name = (currentAlarm != null) ? currentAlarm.name : "S N O O Z E";
        time.soundUri = (currentAlarm != null) ? currentAlarm.soundUri : null;
        time.radioStationIndex = (currentAlarm != null) ? currentAlarm.radioStationIndex : -1;
        time.vibrate = currentAlarm != null && currentAlarm.vibrate;
        boolean liveOnly = RadioPlaylistSnooze.prepare(context, time);
        SqliteIntentService.snooze(context, time);
        if (liveOnly) {
            RadioPlaylistSnooze.markLiveOnly(context, time);
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        Log.d(TAG, TAG + " started");
        if (intent == null) return;
        String action = intent.getAction();

        if (ACTION_AUTO_STOP.equals(action)) {
            SimpleTime alarm = getCurrentlyActiveAlarm();
            long deadline = intent.getLongExtra("autoStopAtMillis", -1L);
            if (alarm != null && alarm.autoStopAtMillis == deadline) {
                stopAlarm(context);
            }
        } else if (ACTION_STOP_ALARM.equals(action)) {
            stopAlarm(context);
        } else if (ACTION_SKIP_ALARM.equals(action)) {
            Bundle bundle = intent.getExtras();
            if (bundle != null) {
                SimpleTime time = new SimpleTime(bundle);
                SqliteIntentService.skipAlarm(context, time);
            }
        } else if (ACTION_SNOOZE_ALARM.equals(action)) {
            snoozeAlarm(context);
        }
    }
}
