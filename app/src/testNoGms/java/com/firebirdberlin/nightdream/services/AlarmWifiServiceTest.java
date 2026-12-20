/*
 * NightDream
 * Copyright (C) 2026 Stefan Fruhner
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

package com.firebirdberlin.nightdream.services;

import static com.firebirdberlin.nightdream.Config.JOB_ID_ALARM_WIFI;
import static com.firebirdberlin.nightdream.Config.JOB_ID_WIFI_SHUTDOWN;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.wifi.WifiManager;
import android.os.Looper;

import com.firebirdberlin.nightdream.Settings;
import com.firebirdberlin.nightdream.models.SimpleTime;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AlarmWifiServiceTest {
    private Context context;
    private SharedPreferences preferences;
    private WifiManager wifi;
    private JobScheduler jobs;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        preferences = context.getSharedPreferences(Settings.PREFS_KEY, Context.MODE_PRIVATE);
        preferences.edit().clear().putBoolean("radioStreamActivateWiFi", true)
                .putString("radioStreamWifiAfterAlarm", "1").commit();
        wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        wifi.setWifiEnabled(false);
    }

    @Test
    public void manualRadioEnablesWifiAndSchedulesRestoration() {
        assertTrue(AlarmWifiService.prepareForManualRadio(context));
        assertTrue(wifi.isWifiEnabled());

        AlarmWifiService.restoreAfterManualRadio(context);

        assertNotNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
    }

    @After
    public void tearDown() {
        AlarmWifiService.restoreAfterManualRadio(context);
        AlarmWifiService.restoreAfterAlarm(context);
        AlarmWifiService.cancelAlarmNetworkWait();
    }

    @Test
    public void wifiAlreadyEnabledIsNotScheduledForShutdown() {
        wifi.setWifiEnabled(true);
        assertFalse(AlarmWifiService.prepareForManualRadio(context));

        AlarmWifiService.restoreAfterManualRadio(context);

        assertNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
        assertTrue(wifi.isWifiEnabled());
    }

    @Test
    public void alarmAndManualRadioKeepWifiUntilBothAreFinished() {
        AlarmWifiService.prepareForAlarm(context);
        AlarmWifiService.prepareForManualRadio(context);

        AlarmWifiService.restoreAfterAlarm(context);
        assertNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
        assertTrue(wifi.isWifiEnabled());

        AlarmWifiService.restoreAfterManualRadio(context);
        assertNotNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
    }

    @Test
    public void restartingRadioCancelsPendingShutdown() {
        AlarmWifiService.prepareForManualRadio(context);
        AlarmWifiService.restoreAfterManualRadio(context);
        AlarmWifiService.prepareForManualRadio(context);

        assertNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
        assertTrue(wifi.isWifiEnabled());
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    public void radioStartedBeforeAlarmShutdownKeepsWifiUntilRadioStops() {
        int shutdownJobId = JOB_ID_WIFI_SHUTDOWN;
        AlarmWifiService.prepareForAlarm(context);
        assertTrue(wifi.isWifiEnabled());

        AlarmWifiService.restoreAfterAlarm(context);
        JobInfo alarmShutdown = jobs.getPendingJob(shutdownJobId);
        assertNotNull(alarmShutdown);
        assertEquals(30000L, alarmShutdown.getMinLatencyMillis());

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(29));
        AlarmWifiService.prepareForManualRadio(context);
        assertNull(jobs.getPendingJob(shutdownJobId));

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        // Deliver even a stale job to verify it cannot interrupt the active radio.
        runWifiShutdownJob();
        assertTrue(wifi.isWifiEnabled());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1));
        assertTrue(wifi.isWifiEnabled());
        assertNull(jobs.getPendingJob(shutdownJobId));

        AlarmWifiService.restoreAfterManualRadio(context);
        JobInfo radioShutdown = jobs.getPendingJob(shutdownJobId);
        assertNotNull(radioShutdown);
        assertEquals(30000L, radioShutdown.getMinLatencyMillis());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(29));
        assertTrue(wifi.isWifiEnabled());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        runWifiShutdownJob();
        assertFalse(wifi.isWifiEnabled());
    }

    private void runWifiShutdownJob() {
        JobParameters parameters = ReflectionHelpers.newInstance(JobParameters.class);
        ReflectionHelpers.setField(parameters, "jobId",
                JOB_ID_WIFI_SHUTDOWN);
        ServiceController<AlarmWifiService> controller =
                Robolectric.buildService(AlarmWifiService.class).create();
        try {
            controller.get().onStartJob(parameters);
        } finally {
            controller.destroy();
        }
    }

    @Test
    public void releasingAnOldSessionCannotReleaseTheNewRadio() {
        AlarmWifiService.WifiToken oldRadio = AlarmWifiService.takeManualRadioToken(context, null);
        AlarmWifiService.prepareForManualRadio(context);
        AlarmWifiService.WifiToken newRadio = AlarmWifiService.takeManualRadioToken(context, null);

        AlarmWifiService.releaseWifiToken(context, oldRadio);
        AlarmWifiService.releaseWifiToken(context, oldRadio);
        assertNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
        assertTrue(wifi.isWifiEnabled());

        AlarmWifiService.releaseWifiToken(context, newRadio);
        assertNotNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
    }

    @Test
    public void takingTheSameServiceTokenTwiceDoesNotCountTwice() {
        assertTrue(AlarmWifiService.prepareForManualRadio(context));
        AlarmWifiService.WifiToken token = AlarmWifiService.takeManualRadioToken(context, null);
        assertNotNull(token);
        assertSame(token, AlarmWifiService.takeManualRadioToken(context, token));
        AlarmWifiService.restoreAfterManualRadio(context);
        assertNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));

        AlarmWifiService.releaseWifiToken(context, token);
        assertNotNull("Remaining owners: " + ReflectionHelpers.getStaticField(
                        AlarmWifiService.class, "activeTokens")
                        + "; originally enabled: "
                        + preferences.getBoolean("wifiWasEnabledBeforeRadioUse", true)
                        + "; preparation: " + preferences.getLong("wifiAlarmPreparationUntil", 0L),
                jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
    }

    @Test
    public void radioStopCannotReleaseARunningAlarmToken() {
        AlarmWifiService.WifiToken alarm = AlarmWifiService.takeAlarmToken(context, null);
        AlarmWifiService.WifiToken radio = AlarmWifiService.takeManualRadioToken(context, null);
        AlarmWifiService.releaseWifiToken(context, radio);
        AlarmWifiService.restoreAfterAlarm(context);
        assertNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));

        AlarmWifiService.releaseWifiToken(context, alarm);
        assertNotNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
    }

    @Test
    public void scheduledPreparationIsTakenOverByTheActualAlarm() {
        JobInfo activation = scheduleUpcomingRadioAlarm();
        runActivationJob(activation);
        assertTrue(wifi.isWifiEnabled());
        AlarmWifiService.WifiToken radio = AlarmWifiService.takeManualRadioToken(context, null);
        AlarmWifiService.releaseWifiToken(context, radio);
        assertNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));

        AlarmWifiService.prepareForAlarm(context);
        AlarmWifiService.WifiToken alarm = AlarmWifiService.takeAlarmToken(context, null);
        AlarmWifiService.releaseWifiToken(context, alarm);
        assertNotNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
    }

    @Test
    public void cancelledPreparationDoesNotKeepWifiReserved() {
        runActivationJob(scheduleUpcomingRadioAlarm());
        AlarmWifiService.cancelJob(context);

        assertNotNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
    }

    @Test
    public void preparationStopsCountingAsAWifiUserAtItsAlarmTime() {
        JobInfo activation = scheduleUpcomingRadioAlarm();
        runActivationJob(activation);
        long alarmTime = activation.getExtras().getLong("alarmTimeMillis");
        assertTrue(AlarmWifiService.hasWifiUsers(context, alarmTime - 1L));
        assertFalse(AlarmWifiService.hasWifiUsers(context, alarmTime));
        assertFalse(AlarmWifiService.hasWifiUsers(context, alarmTime + 1L));
    }

    @Test
    public void staleActivationJobCannotReserveWifiForAReplacedAlarm() {
        JobInfo oldActivation = scheduleUpcomingRadioAlarm();
        SimpleTime later = new SimpleTime(System.currentTimeMillis() + 3600000L);
        later.radioStationIndex = 0;
        AlarmWifiService.scheduleJob(context, later);

        runActivationJob(oldActivation);

        assertFalse(wifi.isWifiEnabled());
    }

    private JobInfo scheduleUpcomingRadioAlarm() {
        SimpleTime next = new SimpleTime(System.currentTimeMillis() + 120000L);
        next.radioStationIndex = 0;
        AlarmWifiService.scheduleJob(context, next);
        return jobs.getPendingJob(JOB_ID_ALARM_WIFI);
    }

    private void runActivationJob(JobInfo job) {
        assertNotNull(job);
        JobParameters parameters = ReflectionHelpers.newInstance(JobParameters.class);
        ReflectionHelpers.setField(parameters, "jobId", job.getId());
        ReflectionHelpers.setField(parameters, "extras", job.getExtras());
        ServiceController<AlarmWifiService> controller =
                Robolectric.buildService(AlarmWifiService.class).create();
        try {
            controller.get().onStartJob(parameters);
        } finally {
            controller.destroy();
        }
    }

    @Test
    public void disabledSettingDoesNotEnableWifi() {
        preferences.edit().putBoolean("radioStreamActivateWiFi", false).commit();

        assertFalse(AlarmWifiService.prepareForManualRadio(context));
        AlarmWifiService.prepareForAlarm(context);

        assertFalse(wifi.isWifiEnabled());
        assertNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
    }
}
