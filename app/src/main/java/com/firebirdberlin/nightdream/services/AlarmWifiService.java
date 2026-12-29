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

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.util.Log;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.firebirdberlin.nightdream.Config;
import com.firebirdberlin.nightdream.Settings;
import com.firebirdberlin.nightdream.Utility;
import com.firebirdberlin.nightdream.models.SimpleTime;

import java.util.HashSet;
import java.util.Set;

public class AlarmWifiService extends JobService {
    private static final String TAG = AlarmWifiService.class.getSimpleName();
    private static final String PREF_MANUAL_RADIO_ACTIVE = "manualRadioWifiActive";
    private static final String PREF_ALARM_ACTIVE = "alarmWifiActive";
    private static final String PREF_WIFI_WAS_ENABLED = "wifiWasEnabledBeforeRadioUse";
    private static final String PREF_SCHEDULED_ALARM = "wifiScheduledRadioAlarm";
    private static final String PREF_PREPARATION_UNTIL = "wifiAlarmPreparationUntil";
    private static final String EXTRA_ALARM_TIME = "alarmTimeMillis";
    private static final long NETWORK_CHECK_INTERVAL_MILLIS = 500L;
    private static final int MAX_NETWORK_CHECK_ATTEMPTS = 120;
    private static final long WIFI_PREPARATION_MILLIS = 5L * 60L * 1000L;
    private static final long WIFI_SHUTDOWN_DELAY_MILLIS = 30000L;
    private static final Object WIFI_LOCK = new Object();
    // Playback ownership belongs to this process; only scheduled preparation is persistent.
    private static final Set<WifiToken> activeTokens = new HashSet<>();
    private static WifiToken pendingManualRadio;
    private static WifiToken pendingAlarm;
    private static NetworkWait alarmNetworkWait;

    static final class WifiToken {
    }

    public static void runWhenNetworkAvailable(
            @NonNull Context context,
            @NonNull Runnable onNetworkAvailable,
            @NonNull Runnable onTimeout) {
        new NetworkWait(context, onNetworkAvailable, onTimeout).run();
    }

    @MainThread
    public static void runWhenAlarmNetworkAvailable(
            @NonNull Context context,
            @NonNull Runnable onNetworkAvailable,
            @NonNull Runnable onTimeout) {
        cancelAlarmNetworkWait();
        alarmNetworkWait = new NetworkWait(context, onNetworkAvailable, onTimeout);
        alarmNetworkWait.run();
    }

    @MainThread
    public static void cancelAlarmNetworkWait() {
        if (alarmNetworkWait != null) {
            alarmNetworkWait.cancel();
            alarmNetworkWait = null;
        }
    }

    @MainThread
    public static boolean isWaitingForAlarmNetwork() {
        return alarmNetworkWait != null;
    }

    public static void runWhenManualRadioNetworkAvailable(
            @NonNull Context context,
            @NonNull Runnable onNetworkAvailable,
            @NonNull Runnable onTimeout) {
        boolean wifiActivationPending = prepareForManualRadio(context);
        if (wifiActivationPending || !Utility.hasNetworkConnection(context)) {
            runWhenNetworkAvailable(context, onNetworkAvailable, onTimeout);
        } else {
            onNetworkAvailable.run();
        }
    }

    static final class NetworkWait implements Runnable {
        private final Context context;
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final Runnable onNetworkAvailable;
        private final Runnable onTimeout;
        private int attempt;
        private boolean cancelled;

        NetworkWait(Context context, Runnable onNetworkAvailable, Runnable onTimeout) {
            this.context = context.getApplicationContext();
            this.onNetworkAvailable = onNetworkAvailable;
            this.onTimeout = onTimeout;
        }

        @Override
        public void run() {
            if (cancelled) return;
            boolean available = Utility.hasNetworkConnection(context);
            if (available || attempt >= MAX_NETWORK_CHECK_ATTEMPTS) {
                if (alarmNetworkWait == this) {
                    alarmNetworkWait = null;
                }
                if (available) {
                    onNetworkAvailable.run();
                } else {
                    onTimeout.run();
                }
                return;
            }
            attempt++;
            handler.postDelayed(this, NETWORK_CHECK_INTERVAL_MILLIS);
        }

        void cancel() {
            cancelled = true;
            handler.removeCallbacks(this);
        }
    }

    public static boolean prepareForManualRadio(Context context) {
        return acquirePendingWifi(context, false);
    }

    public static void prepareForAlarm(Context context) {
        acquirePendingWifi(context, true);
    }

    public static void transferAlarmToManualRadio(Context context) {
        acquirePendingWifi(context, false);
    }

    private static boolean acquirePendingWifi(Context context, boolean alarm) {
        synchronized (WIFI_LOCK) {
            if (!new Settings(context).radioStreamActivateWiFi) return false;
            if (alarm) {
                if (pendingAlarm == null) {
                    pendingAlarm = newToken();
                }
                preferences(context).edit().remove(PREF_PREPARATION_UNTIL).apply();
            } else if (pendingManualRadio == null) {
                pendingManualRadio = newToken();
            }
            return enableWifiForUse(context);
        }
    }

    @Nullable
    static WifiToken takeManualRadioToken(@NonNull Context context, @Nullable WifiToken previous) {
        return takeToken(context, previous, false);
    }

    @Nullable
    static WifiToken takeAlarmToken(@NonNull Context context, @Nullable WifiToken previous) {
        return takeToken(context, previous, true);
    }

    private static WifiToken takeToken(Context context, WifiToken previous, boolean alarm) {
        synchronized (WIFI_LOCK) {
            WifiToken token = alarm ? pendingAlarm : pendingManualRadio;
            if (!new Settings(context).radioStreamActivateWiFi) {
                releaseWifiToken(context, token);
                return previous;
            }
            if (alarm) {
                pendingAlarm = null;
                preferences(context).edit().remove(PREF_PREPARATION_UNTIL).apply();
            } else {
                pendingManualRadio = null;
            }
            if (token == null) {
                token = activeTokens.contains(previous) ? previous : newToken();
            }
            enableWifiForUse(context);
            if (previous != token) {
                releaseWifiToken(context, previous);
            }
            return token;
        }
    }

    private static WifiToken newToken() {
        WifiToken token = new WifiToken();
        activeTokens.add(token);
        return token;
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(Settings.PREFS_KEY, 0);
    }

    private static boolean enableWifiForUse(Context context) {
        Context appContext = context.getApplicationContext();
        cancelShutdownJob(appContext);
        WifiManager wifi = (WifiManager) appContext.getSystemService(Context.WIFI_SERVICE);
        SharedPreferences preferences = preferences(appContext);
        SharedPreferences.Editor editor = preferences.edit()
                .remove(PREF_MANUAL_RADIO_ACTIVE).remove(PREF_ALARM_ACTIVE);
        if (!preferences.contains(PREF_WIFI_WAS_ENABLED)) {
            editor.putBoolean(PREF_WIFI_WAS_ENABLED, wifi != null && wifi.isWifiEnabled());
        }
        editor.apply();
        if (wifi == null || wifi.isWifiEnabled()) return false;
        setWifiEnabled(appContext, true);
        return true;
    }

    public static void restoreAfterManualRadio(Context context) {
        synchronized (WIFI_LOCK) {
            releaseWifiToken(context, pendingManualRadio);
        }
    }

    public static void scheduleJob(Context context, SimpleTime nextAlarmTime) {
        Settings settings = new Settings(context);
        if (!settings.radioStreamActivateWiFi || nextAlarmTime.radioStationIndex < 0) {
            cancelJob(context);
            return;
        }

        ComponentName serviceComponent = new ComponentName(context, AlarmWifiService.class);
        JobInfo.Builder builder = new JobInfo.Builder(Config.JOB_ID_ALARM_WIFI, serviceComponent);
        builder.setPersisted(true);
        builder.setRequiresCharging(false);
        long alarmTime = nextAlarmTime.getMillis();
        long now = System.currentTimeMillis();
        long delay = Math.max(0L, alarmTime - now - WIFI_PREPARATION_MILLIS);
        PersistableBundle extras = new PersistableBundle();
        extras.putLong(EXTRA_ALARM_TIME, alarmTime);
        builder.setExtras(extras);
        synchronized (WIFI_LOCK) {
            // Register immediately when preparation is due, before Android dispatches either job.
            if (delay == 0L && alarmTime > now) {
                registerAlarmPreparation(context, alarmTime);
            } else {
                preferences(context).edit().putLong(PREF_SCHEDULED_ALARM, alarmTime)
                        .remove(PREF_PREPARATION_UNTIL).apply();
                scheduleShutdownIfUnused(context);
            }
        }

        builder.setMinimumLatency(delay);
        builder.setOverrideDeadline(delay + 30000L);

        JobScheduler jobScheduler = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (jobScheduler != null && jobScheduler.schedule(builder.build()) != JobScheduler.RESULT_SUCCESS) {
            Log.e(TAG, "Unable to schedule WiFi activation");
        }
    }

    private static void registerAlarmPreparation(Context context, long alarmTime) {
        preferences(context).edit()
                .putLong(PREF_SCHEDULED_ALARM, alarmTime)
                .putLong(PREF_PREPARATION_UNTIL, alarmTime).apply();
        cancelShutdownJob(context);
    }

    public static void cancelJob(Context context) {
        cancelScheduledActivation(context);
        restoreAfterAlarm(context);
    }

    public static void cancelScheduledActivation(Context context) {
        JobScheduler jobScheduler = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (jobScheduler != null) {
            jobScheduler.cancel(Config.JOB_ID_ALARM_WIFI);
        }
        synchronized (WIFI_LOCK) {
            preferences(context).edit().remove(PREF_SCHEDULED_ALARM)
                    .remove(PREF_PREPARATION_UNTIL).apply();
        }
    }

    public static void restoreAfterAlarm(Context context) {
        synchronized (WIFI_LOCK) {
            preferences(context).edit().remove(PREF_PREPARATION_UNTIL).apply();
            releaseWifiToken(context, pendingAlarm);
            scheduleShutdownIfUnused(context);
        }
    }

    static void releaseWifiToken(@NonNull Context context, @Nullable WifiToken token) {
        synchronized (WIFI_LOCK) {
            if (token == null || !activeTokens.remove(token)) return;
            if (pendingManualRadio == token) {
                pendingManualRadio = null;
            }
            if (pendingAlarm == token) {
                pendingAlarm = null;
            }
            scheduleShutdownIfUnused(context);
        }
    }

    static boolean hasWifiUsers(@NonNull Context context, long nowMillis) {
        return !Utility.isEmpty(activeTokens) || isPreparingAlarm(context, nowMillis);
    }

    private static boolean isPreparingAlarm(Context context, long nowMillis) {
        SharedPreferences preferences = preferences(context);
        long preparationUntil = preferences.getLong(PREF_PREPARATION_UNTIL, 0L);
        return preparationUntil > nowMillis
                && preparationUntil == preferences.getLong(PREF_SCHEDULED_ALARM, 0L);
    }

    private static void scheduleShutdownIfUnused(Context context) {
        if (!hasWifiUsers(context, System.currentTimeMillis())
                && preferences(context).contains(PREF_WIFI_WAS_ENABLED)) {
            JobScheduler jobs = (JobScheduler) context.getSystemService(
                    Context.JOB_SCHEDULER_SERVICE);
            if (jobs == null || jobs.getPendingJob(Config.JOB_ID_WIFI_SHUTDOWN) == null) {
                scheduleWifiShutdown(context.getApplicationContext());
            }
        }
    }

    private static void scheduleWifiShutdown(Context context) {
        Settings settings = new Settings(context);
        SharedPreferences preferences = context.getSharedPreferences(Settings.PREFS_KEY, 0);
        if (!settings.radioStreamActivateWiFi || settings.radioStreamWifiAfterAlarm == 2
                || (settings.radioStreamWifiAfterAlarm == 1
                && preferences.getBoolean(PREF_WIFI_WAS_ENABLED, true))) {
            clearWifiSession(context);
            return;
        }

        ComponentName serviceComponent = new ComponentName(context, AlarmWifiService.class);
        JobInfo job = new JobInfo.Builder(Config.JOB_ID_WIFI_SHUTDOWN, serviceComponent)
                .setPersisted(true)
                .setMinimumLatency(WIFI_SHUTDOWN_DELAY_MILLIS)
                .setOverrideDeadline(WIFI_SHUTDOWN_DELAY_MILLIS)
                .build();
        JobScheduler jobScheduler = (JobScheduler) context.getSystemService(
                Context.JOB_SCHEDULER_SERVICE
        );
        if (jobScheduler == null
                || jobScheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) {
            Log.e(TAG, "Unable to schedule WiFi shutdown");
        }
    }

    private static void shutdownWifiIfUnused(Context context) {
        synchronized (WIFI_LOCK) {
            SharedPreferences preferences = context.getSharedPreferences(Settings.PREFS_KEY, 0);
            if (!hasWifiUsers(context, System.currentTimeMillis())
                    && preferences.contains(PREF_WIFI_WAS_ENABLED)) {
                Settings settings = new Settings(context);
                boolean shouldTurnOff = settings.radioStreamActivateWiFi
                        && settings.radioStreamWifiAfterAlarm != 2
                        && (settings.radioStreamWifiAfterAlarm == 0
                        || !preferences.getBoolean(PREF_WIFI_WAS_ENABLED, true));
                if (shouldTurnOff) {
                    setWifiEnabled(context, false);
                }
                clearWifiSession(context);
            }
        }
    }

    private static void cancelShutdownJob(Context context) {
        JobScheduler jobScheduler = (JobScheduler) context.getSystemService(
                Context.JOB_SCHEDULER_SERVICE
        );
        if (jobScheduler != null) {
            jobScheduler.cancel(Config.JOB_ID_WIFI_SHUTDOWN);
        }
    }

    private static void clearWifiSession(Context context) {
        context.getSharedPreferences(Settings.PREFS_KEY, 0).edit()
                .remove(PREF_WIFI_WAS_ENABLED)
                .apply();
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        if (params.getJobId() == Config.JOB_ID_WIFI_SHUTDOWN) {
            shutdownWifiIfUnused(this);
        } else {
            synchronized (WIFI_LOCK) {
                SharedPreferences preferences = preferences(this);
                PersistableBundle extras = params.getExtras();
                long alarmTime = extras == null ? 0L : extras.getLong(EXTRA_ALARM_TIME, 0L);
                if (new Settings(this).radioStreamActivateWiFi
                        && alarmTime > System.currentTimeMillis()
                        && alarmTime == preferences.getLong(PREF_SCHEDULED_ALARM, 0L)) {
                    registerAlarmPreparation(this, alarmTime);
                    enableWifiForUse(this);
                }
            }
        }
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }

    private static void setWifiEnabled(Context context, boolean enabled) {
        WifiManager wifiManager = (WifiManager) context.getApplicationContext()
                .getSystemService(Context.WIFI_SERVICE);
        if (wifiManager == null) {
            return;
        }
        try {
            boolean success = wifiManager.setWifiEnabled(enabled);
            Log.i(TAG, "WiFi is " + (success ? "" : "not ")
                    + (enabled ? "enabled" : "disabled"));
        } catch (SecurityException exception) {
            Log.w(TAG, "Cannot change WiFi state on this device", exception);
        }
    }

}
