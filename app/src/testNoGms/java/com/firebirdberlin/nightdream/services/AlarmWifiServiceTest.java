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
import android.os.PersistableBundle;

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

    static void runWifiShutdownJob() {
        runJob(JOB_ID_WIFI_SHUTDOWN, null);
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
    public void immediatePreparationRegistersBeforeAndroidEnablesWifi() {
        JobInfo activation = scheduleUpcomingRadioAlarm();
        assertTrue(AlarmWifiService.hasWifiUsers(context, System.currentTimeMillis()));
        assertFalse(wifi.isWifiEnabled());
        runActivationJob(activation);
        runActivationJob(activation);
        assertTrue(wifi.isWifiEnabled());
        AlarmWifiService.cancelJob(context);
        assertFalse(AlarmWifiService.hasWifiUsers(context, System.currentTimeMillis()));
        assertNotNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
    }

    @Test
    public void cancellingShortSnoozeDoesNotReleaseManualRadio() {
        scheduleSnooze(4);
        AlarmWifiService.WifiToken radio = AlarmWifiService.takeManualRadioToken(context, null);
        AlarmWifiService.cancelJob(context);
        assertNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
        AlarmWifiService.releaseWifiToken(context, radio);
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
    @LooperMode(LooperMode.Mode.PAUSED)
    public void skippingLastPreparedRadioAlarmTurnsWifiOffAfterThirtySeconds() {
        SimpleTime first = prepareRadioAlarmForSkip();
        SqliteIntentService.skipAlarm(context, first);

        assertNull(jobs.getPendingJob(JOB_ID_ALARM_WIFI));
        verifyWifiShutsDownAfterSkip();
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    public void skippingDailyRadioAlarmTurnsWifiOffAndSchedulesTomorrow() {
        SimpleTime daily = radioAlarmIn(2);
        for (int day : SimpleTime.DAYS) {
            daily.addRecurringDay(day);
        }
        prepareRadioAlarmForSkip(daily);
        SqliteIntentService.skipAlarm(context, daily);

        JobInfo activation = jobs.getPendingJob(JOB_ID_ALARM_WIFI);
        assertNotNull(activation);
        assertTrue(activation.getMinLatencyMillis() > Duration.ofHours(22).toMillis());
        assertTrue(activation.getMinLatencyMillis() < Duration.ofHours(26).toMillis());
        verifyWifiShutsDownAfterSkip();
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    public void skippingPreparedAlarmKeepsWifiForAnotherRadioAlarmInFourMinutes() {
        SimpleTime first = prepareRadioAlarmForSkip();
        SimpleTime next = radioAlarmIn(4);
        SqliteIntentService.saveTime(context, next);
        SqliteIntentService.skipAlarm(context, first);

        JobInfo activation = jobs.getPendingJob(JOB_ID_ALARM_WIFI);
        assertNotNull(activation);
        assertEquals(next.getMillis(), activation.getExtras().getLong("alarmTimeMillis"));
        assertNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30));
        runWifiShutdownJob();
        assertTrue(wifi.isWifiEnabled());
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    public void skippingPreparedAlarmAllowsShutdownWhenNextRadioAlarmIsLater() {
        SimpleTime first = prepareRadioAlarmForSkip();
        SimpleTime next = radioAlarmIn(10);
        SqliteIntentService.saveTime(context, next);
        SqliteIntentService.skipAlarm(context, first);

        JobInfo activation = jobs.getPendingJob(JOB_ID_ALARM_WIFI);
        assertNotNull(activation);
        assertEquals(next.getMillis(), activation.getExtras().getLong("alarmTimeMillis"));
        verifyWifiShutsDownAfterSkip();
    }

    private SimpleTime prepareRadioAlarmForSkip() {
        return prepareRadioAlarmForSkip(radioAlarmIn(2));
    }

    private SimpleTime prepareRadioAlarmForSkip(SimpleTime first) {
        preferences.edit().putString("radioStreamWifiAfterAlarm", "0").commit();
        SqliteIntentService.saveTime(context, first);
        runActivationJob(jobs.getPendingJob(JOB_ID_ALARM_WIFI));
        assertTrue(wifi.isWifiEnabled());
        assertNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
        return first;
    }

    private SimpleTime radioAlarmIn(int minutes) {
        SimpleTime alarm = new SimpleTime(System.currentTimeMillis() + minutes * 60000L);
        alarm.isActive = true;
        alarm.radioStationIndex = 0;
        return alarm;
    }

    private void verifyWifiShutsDownAfterSkip() {
        JobInfo shutdown = jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN);
        assertNotNull(shutdown);
        assertEquals(30000L, shutdown.getMinLatencyMillis());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(29));
        assertTrue(wifi.isWifiEnabled());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        runWifiShutdownJob();
        assertFalse(wifi.isWifiEnabled());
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

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    public void fourMinuteSnoozeKeepsWifiWhenActivationRunsFirst() {
        verifyActivationBeforeShutdown(4);
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    public void fiveMinuteSnoozeKeepsWifiWhenActivationRunsFirst() {
        verifyActivationBeforeShutdown(5);
    }

    private void verifyActivationBeforeShutdown(int minutes) {
        runActivationJob(scheduleSnooze(minutes));
        assertNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30));
        runWifiShutdownJob();
        assertTrue(wifi.isWifiEnabled());
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    public void fourMinuteSnoozeKeepsWifiWhenShutdownRunsFirst() {
        scheduleSnooze(4);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30));
        if (jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN) != null) {
            runWifiShutdownJob();
        }
        assertTrue("WiFi switched off after 30 seconds", wifi.isWifiEnabled());
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    public void fourMinuteSnoozeHandsWifiToNextAlarmEvenIfActivationNeverRuns() {
        JobInfo activation = scheduleSnooze(4);
        long trigger = activation.getExtras().getLong("alarmTimeMillis");
        long remaining = trigger - System.currentTimeMillis();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(remaining - 1L));
        runWifiShutdownJob();
        assertTrue(wifi.isWifiEnabled());
        assertTrue(AlarmWifiService.hasWifiUsers(context, System.currentTimeMillis()));

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1));
        AlarmWifiService.cancelScheduledActivation(context);
        AlarmWifiService.prepareForAlarm(context);
        AlarmWifiService.WifiToken alarm = AlarmWifiService.takeAlarmToken(context, null);
        runWifiShutdownJob();
        boolean enabledDuringAlarm = wifi.isWifiEnabled();
        AlarmWifiService.releaseWifiToken(context, alarm);
        assertTrue(enabledDuringAlarm);
        assertNotNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    public void fiveMinuteSnoozeRejectsAlreadyDispatchedShutdown() {
        JobInfo activation = scheduleSnooze(5);
        assertNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30));
        runWifiShutdownJob();
        assertTrue(wifi.isWifiEnabled());
        long trigger = activation.getExtras().getLong("alarmTimeMillis");
        assertTrue(AlarmWifiService.hasWifiUsers(context, trigger - 1L));
        assertFalse(AlarmWifiService.hasWifiUsers(context, trigger));
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    public void fiveMinuteSnoozeKeepsWifiUntilDelayedActivation() {
        JobInfo activation = scheduleSnooze(5);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30));
        runWifiShutdownJob();
        assertTrue(wifi.isWifiEnabled());
        runActivationJob(activation);
        AlarmWifiService.cancelJob(context);
        assertFalse(AlarmWifiService.hasWifiUsers(context, System.currentTimeMillis()));
        assertNotNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    public void sixMinuteSnoozeAllowsShutdownUntilPreparationStarts() {
        JobInfo activation = scheduleSnooze(6);
        assertFalse(AlarmWifiService.hasWifiUsers(context, System.currentTimeMillis()));
        assertTrue(activation.getMinLatencyMillis() > 59000L);
        assertTrue(activation.getMinLatencyMillis() <= 60000L);
        assertNotNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30));
        runWifiShutdownJob();
        assertFalse(wifi.isWifiEnabled());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30));
        runActivationJob(activation);
        assertTrue(wifi.isWifiEnabled());
        assertTrue(AlarmWifiService.hasWifiUsers(context, System.currentTimeMillis()));
    }

    @Test
    public void cancellingShortSnoozeReleasesWifiBeforeActivation() {
        scheduleSnooze(4);
        AlarmWifiService.cancelJob(context);
        assertFalse(AlarmWifiService.hasWifiUsers(context, System.currentTimeMillis()));
        assertNotNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
    }

    @Test
    public void postponingShortSnoozeReleasesWifiDespiteOldActivation() {
        JobInfo old = scheduleSnooze(4);
        scheduleRadioAlarm(10);
        runActivationJob(old);
        assertFalse(AlarmWifiService.hasWifiUsers(context, System.currentTimeMillis()));
        assertNotNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
    }

    private JobInfo scheduleSnooze(int minutes) {
        AlarmWifiService.prepareForAlarm(context);
        assertTrue(wifi.isWifiEnabled());
        AlarmWifiService.WifiToken alarm = AlarmWifiService.takeAlarmToken(context, null);
        AlarmWifiService.restoreAfterAlarm(context);
        AlarmWifiService.releaseWifiToken(context, alarm);

        assertNotNull(jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
        return scheduleRadioAlarm(minutes);
    }

    private JobInfo scheduleRadioAlarm(int minutes) {
        SimpleTime snooze = new SimpleTime(System.currentTimeMillis() + minutes * 60000L);
        snooze.radioStationIndex = 0;
        AlarmWifiService.scheduleJob(context, snooze);

        JobInfo activation = jobs.getPendingJob(JOB_ID_ALARM_WIFI);
        assertNotNull(activation);
        if (minutes <= 5) {
            assertEquals(0L, activation.getMinLatencyMillis());
            assertEquals(30000L, activation.getMaxExecutionDelayMillis());
        }
        return activation;
    }

    private JobInfo scheduleUpcomingRadioAlarm() {
        return scheduleRadioAlarm(2);
    }

    static void runActivationJob(JobInfo job) {
        assertNotNull(job);
        runJob(job.getId(), job.getExtras());
    }

    private static void runJob(int id, PersistableBundle extras) {
        JobParameters parameters = ReflectionHelpers.newInstance(JobParameters.class);
        ReflectionHelpers.setField(parameters, "jobId", id);
        ReflectionHelpers.setField(parameters, "extras", extras);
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
