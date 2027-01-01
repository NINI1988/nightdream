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
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Looper;

import com.firebirdberlin.nightdream.AlarmTestFixtures;
import com.firebirdberlin.nightdream.DataSource;
import com.firebirdberlin.nightdream.Settings;
import com.firebirdberlin.nightdream.models.SimpleTime;
import com.firebirdberlin.nightdream.receivers.WakeUpReceiver;
import com.firebirdberlin.nightdream.viewmodels.AlarmClockViewModel;
import com.firebirdberlin.radiostreamapi.models.RadioStation;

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
import org.robolectric.shadows.ShadowAlarmManager;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AlarmHandlerReliabilityTest {
    public static class TestAlarmService extends AlarmService {
        @Override
        public void AlarmPlay() {
        }
    }

    @Test
    public void redeliveredLocalAlarmRestoresActiveAlarm() {
        alarm.autoStopAtMillis = System.currentTimeMillis() + 600000L;
        alarm.radioStationIndex = -1;
        AlarmHandlerService.setCurrentlyActiveAlarm(null);
        Intent intent = new Intent(context, AlarmService.class);
        intent.putExtra("start alarm", true);
        intent.putExtras(alarm.toBundle());
        ServiceController<TestAlarmService> controller =
                Robolectric.buildService(TestAlarmService.class).create();
        try {
            AlarmService service = controller.get();
            service.onStartCommand(intent, android.app.Service.START_FLAG_REDELIVERY, 1);
            assertNotNull(AlarmHandlerService.getCurrentlyActiveAlarm());
            assertEquals(alarm.autoStopAtMillis,
                    AlarmHandlerService.getCurrentlyActiveAlarm().autoStopAtMillis);
        } finally {
            controller.destroy();
        }
    }

    @Test
    public void redeliveredExpiredLocalAlarmDoesNotRestart() {
        alarm.autoStopAtMillis = System.currentTimeMillis() - 1;
        AlarmHandlerService.setCurrentlyActiveAlarm(null);
        Intent intent = new Intent(context, AlarmService.class);
        intent.putExtra("start alarm", true);
        intent.putExtras(alarm.toBundle());
        ServiceController<TestAlarmService> controller =
                Robolectric.buildService(TestAlarmService.class).create();
        try {
            assertEquals(android.app.Service.START_NOT_STICKY,
                    controller.get().onStartCommand(intent,
                            android.app.Service.START_FLAG_REDELIVERY, 1));
            assertFalse(AlarmService.isRunning);
        } finally {
            controller.destroy();
        }
    }
    private Context context;
    private SimpleTime alarm;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences(Settings.PREFS_KEY, 0).edit().clear()
                .putBoolean("radioStreamActivateWiFi", true).commit();
        AlarmService.isRunning = false;
        RadioStreamService.isRunning = false;
        RadioStreamService.streamingMode = RadioStreamService.StreamingMode.INACTIVE;
        AlarmHandlerService.cancel(context);
        AlarmHandlerService.setCurrentlyActiveAlarm(null);
        AlarmTestFixtures.clearAlarmDatabase(context);
        AlarmClockViewModel.setNextAlarm(null);
        shadowOf(Looper.getMainLooper()).idle();
        RadioStation station = new RadioStation();
        station.name = "Playlist";
        station.countryCode = "DE";
        station.stream = "https://example.invalid/radio";
        station.favIcon = "";
        station.playlistIntroMinutes = 5;
        new Settings(context).persistFavoriteRadioStation(station, 0);
        alarm = new SimpleTime(7, 0);
        alarm.name = "Morning";
        alarm.radioStationIndex = 0;
        alarm.soundUri = "content://alarm/selected";
        alarm.vibrate = true;
        network(false);
        AlarmHandlerService.setCurrentlyActiveAlarm(alarm);
    }

    @After
    public void tearDown() {
        AlarmHandlerService.cancel(context);
        AlarmWifiService.restoreAfterAlarm(context);
        AlarmWifiService.restoreAfterManualRadio(context);
        AlarmHandlerService.setCurrentlyActiveAlarm(null);
        AlarmTestFixtures.clearAlarmDatabase(context);
        AlarmClockViewModel.setNextAlarm(null);
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test
    public void automaticSnoozePreservesDeadlineInDatabaseAndIntent() {
        alarm.autoStopAtMillis = System.currentTimeMillis() + 600000L;
        AlarmHandlerService.autoSnooze(context);
        SimpleTime next = nextAlarm();
        assertNotNull(next);
        assertEquals(alarm.autoStopAtMillis, new SimpleTime(next.toBundle()).autoStopAtMillis);
    }

    @Test
    public void automaticSnoozeAtDeadlineEndsAlarm() {
        alarm.autoStopAtMillis = System.currentTimeMillis() + 300000L;
        AlarmHandlerService.autoSnooze(context);
        assertNull(nextAlarm());
        assertNull(AlarmHandlerService.getCurrentlyActiveAlarm());
    }

    @Test
    public void manualSnoozeStartsNewHour() {
        alarm.autoStopAtMillis = System.currentTimeMillis() + 1000L;
        long start = System.currentTimeMillis();
        AlarmHandlerService.snooze(context);
        SimpleTime next = nextAlarm();
        assertNotNull(next);
        assertEquals(start + 3600000L, next.autoStopAtMillis, 1000L);
    }

    @Test
    public void ringingAlarmStopsAtConfiguredDeadline() {
        context.getSharedPreferences(Settings.PREFS_KEY, 0).edit()
                .putInt("alarmAutoStopMinutes", 10).commit();
        AlarmHandlerService.start(context);
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        ShadowAlarmManager.ScheduledAlarm scheduled =
                shadowOf(alarms).getScheduledAlarms().get(0);
        assertEquals(System.currentTimeMillis() + 600000L, alarm.autoStopAtMillis, 1000L);
        assertEquals(alarm.autoStopAtMillis, scheduled.getTriggerAtMs());
        Intent stop = shadowOf(scheduled.operation).getSavedIntent();
        new AlarmHandlerService().onReceive(context, stop);
        assertNull(AlarmHandlerService.getCurrentlyActiveAlarm());
        assertNull(nextAlarm());
    }

    @Test
    public void oldDeadlineDoesNotStopLaterAlarm() {
        AlarmHandlerService.start(context);
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        PendingIntent operation = shadowOf(alarms).getScheduledAlarms().get(0).operation;
        Intent oldStop = shadowOf(operation).getSavedIntent();
        AlarmHandlerService.stop(context);
        SimpleTime later = new SimpleTime(8, 0);
        later.autoStopAtMillis = alarm.autoStopAtMillis + 600000L;
        AlarmHandlerService.setCurrentlyActiveAlarm(later);
        new AlarmHandlerService().onReceive(context, oldStop);
        assertEquals(later, AlarmHandlerService.getCurrentlyActiveAlarm());
    }

    private SimpleTime nextAlarm() {
        DataSource db = new DataSource(context);
        db.open();
        try {
            return db.getNextAlarmToSchedule();
        } finally {
            db.close();
        }
    }

    @Test
    public void offlineRadioStartsLocalToneWithinOneMinute() {
        AlarmHandlerService.start(context);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));
        assertStarted(AlarmService.class);
    }

    @Test
    public void waitingForNetworkStillCountsAsAnActiveAlarm() {
        AlarmHandlerService.start(context);
        assertTrue("Snooze and stop must be available during the WiFi wait",
                AlarmHandlerService.alarmIsRunning());
    }

    @Test
    public void stopDuringWifiWaitPreventsLateFallback() {
        AlarmHandlerService.start(context);
        AlarmHandlerService.stop(context);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test
    public void stopDuringWifiWaitPreventsLateRadioStart() {
        AlarmHandlerService.start(context);
        AlarmHandlerService.stop(context);
        network(true);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test
    public void snoozeDuringWifiWaitDoesNotRingBeforeSnoozeEnds() {
        AlarmHandlerService.start(context);
        AlarmHandlerService.snooze(context);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        assertNotNull("Snooze must actually schedule another alarm", manager.getNextAlarmClock());
    }

    @Test
    public void fourMinuteRadioSnoozeWithImmediateWifiActivation() {
        verifyRadioSnooze(false);
    }

    @Test
    public void fourMinuteRadioSnoozeWithDelayedWifiActivation() {
        verifyRadioSnooze(true);
    }

    private void verifyRadioSnooze(boolean delayedActivation) {
        context.getSharedPreferences(Settings.PREFS_KEY, 0).edit()
                .putInt("snoozeTimeInMinutes", 4)
                .putString("radioStreamWifiAfterAlarm", "0").apply();
        network(true);
        WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        wifi.setWifiEnabled(true);
        AlarmHandlerService.start(context);
        ServiceController<RadioStreamService> radio = startRadioService();
        long start = System.currentTimeMillis();
        try {
            AlarmHandlerService.snooze(context);
            Intent stop = shadowOf(RuntimeEnvironment.getApplication()).getNextStoppedService();
            assertNotNull(stop);
            assertEquals(RadioStreamService.class.getName(), stop.getComponent().getClassName());
            // The stop request has returned, but Android has not destroyed the old service yet.
            JobScheduler jobs = (JobScheduler) context.getSystemService(
                    Context.JOB_SCHEDULER_SERVICE);
            assertNotNull(jobs.getPendingJob(JOB_ID_ALARM_WIFI));
            assertTrue(RadioStreamService.alarmIsRunning);
        } finally {
            radio.destroy();
        }

        verifyScheduledRadioRestart(start, wifi, delayedActivation);
    }

    private void verifyScheduledRadioRestart(
            long start, WifiManager wifi, boolean delayedActivation) {
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        assertNotNull(alarms.getNextAlarmClock());
        long trigger = alarms.getNextAlarmClock().getTriggerTime();
        assertEquals(start + 240000L, trigger, 1000L);
        PendingIntent operation = shadowOf(alarms).getNextScheduledAlarm().operation;
        Intent wakeUp = shadowOf(operation).getSavedIntent();
        JobScheduler jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        JobInfo activation = jobs.getPendingJob(JOB_ID_ALARM_WIFI);
        assertNull("Old radio cleanup scheduled a shutdown during snooze",
                jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN));
        // Android may dispatch either job first at the shared 30-second deadline.
        if (!delayedActivation && activation != null) {
            AlarmWifiServiceTest.runActivationJob(activation);
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30));
        if (jobs.getPendingJob(JOB_ID_WIFI_SHUTDOWN) != null) {
            AlarmWifiServiceTest.runWifiShutdownJob();
        }
        boolean enabledAfterShutdown = wifi.isWifiEnabled();
        if (delayedActivation && activation != null) {
            AlarmWifiServiceTest.runActivationJob(activation);
        }
        long remaining = trigger - System.currentTimeMillis();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(remaining - 1L));
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
        assertTrue("WiFi off before second alarm", wifi.isWifiEnabled());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1));
        new WakeUpReceiver().onReceive(context, wakeUp);
        startRadioService().destroy();
        assertTrue("WiFi switched off after 30 seconds", enabledAfterShutdown);
    }

    private ServiceController<RadioStreamService> startRadioService() {
        Intent start = shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService();
        assertNotNull(start);
        assertEquals(RadioStreamService.class.getName(), start.getComponent().getClassName());
        assertNotNull(start.getExtras());
        assertEquals(alarm.radioStationIndex, new SimpleTime(start.getExtras()).radioStationIndex);
        ServiceController<RadioStreamService> radio =
                Robolectric.buildService(RadioStreamService.class, start).create();
        radio.get().onStartCommand(start, 0, 1);
        assertTrue(RadioStreamService.alarmIsRunning);
        return radio;
    }

    @Test
    public void snoozeDuringWifiWaitIgnoresNetworkReturning() {
        AlarmHandlerService.start(context);
        AlarmHandlerService.snooze(context);
        network(true);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test
    public void newerAlarmInvalidatesEarlierNetworkWait() {
        AlarmHandlerService.start(context);
        SimpleTime newer = new SimpleTime(7, 1);
        newer.name = "Newer";
        newer.radioStationIndex = -1;
        AlarmHandlerService.setCurrentlyActiveAlarm(newer);
        AlarmHandlerService.start(context);
        assertStarted(AlarmService.class);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));
        assertNull("The earlier alarm must not start a second service",
                shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test
    public void cancellationActuallyRemovesFurtherNetworkChecks() {
        AtomicInteger checks = new AtomicInteger();
        AtomicInteger callbacks = new AtomicInteger();
        Context observedContext = new ContextWrapper(context) {
            @Override
            public Context getApplicationContext() {
                return this;
            }

            @Override
            public Object getSystemService(String name) {
                if (Context.CONNECTIVITY_SERVICE.equals(name)) {
                    checks.incrementAndGet();
                }
                return super.getSystemService(name);
            }
        };
        AlarmWifiService.runWhenAlarmNetworkAvailable(observedContext,
                callbacks::incrementAndGet, callbacks::incrementAndGet);
        assertEquals(1, checks.get());

        AlarmWifiService.cancelAlarmNetworkWait();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));

        assertEquals("Cancelled waits must stop checking, not only ignore their results",
                1, checks.get());
        assertEquals(0, callbacks.get());
        assertFalse(AlarmWifiService.isWaitingForAlarmNetwork());
    }

    @Test
    public void connectionReadyCompletesWaitAndStartsRadioOnlyOnce() {
        AlarmHandlerService.start(context);
        network(true);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));

        assertStarted(RadioStreamService.class);
        assertFalse(AlarmWifiService.isWaitingForAlarmNetwork());
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test
    public void timeoutCompletesWaitAndStartsLocalAlarmOnlyOnce() {
        AlarmHandlerService.start(context);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(120));

        assertStarted(AlarmService.class);
        assertFalse(AlarmWifiService.isWaitingForAlarmNetwork());
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test
    public void nextSnoozeAttemptStartsItsOwnNetworkWait() {
        AlarmHandlerService.start(context);
        AlarmHandlerService.snooze(context);
        DataSource db = new DataSource(context);
        db.open();
        SimpleTime next;
        try {
            next = db.getNextAlarmToSchedule();
        } finally {
            db.close();
        }
        assertNotNull(next);
        AlarmHandlerService.setCurrentlyActiveAlarm(next);
        AlarmHandlerService.start(context);
        assertTrue(AlarmWifiService.isWaitingForAlarmNetwork());
        network(true);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));

        assertStarted(RadioStreamService.class);
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test
    public void cancellingAlarmDoesNotCancelIndependentManualRadioWait() {
        AtomicInteger manualStarts = new AtomicInteger();
        AlarmWifiService.runWhenNetworkAvailable(context,
                manualStarts::incrementAndGet, () -> { throw new AssertionError("Timeout"); });
        AlarmHandlerService.start(context);
        AlarmHandlerService.stop(context);
        network(true);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));

        assertEquals(1, manualStarts.get());
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test
    public void snoozePreservesToneVibrationAndName() {
        long before = System.currentTimeMillis();
        AlarmHandlerService.snooze(context);
        DataSource db = new DataSource(context);
        db.open();
        try {
            SimpleTime next = db.getNextAlarmToSchedule();
            assertNotNull(next);
            assertEquals(alarm.name, next.name);
            assertEquals(alarm.soundUri, next.soundUri);
            assertTrue(next.vibrate);
            assertTrue(RadioPlaylistSnooze.isLiveOnly(context, next));
            assertTrue(next.getMillis() >= before + 299000L);
            assertTrue(next.getMillis() <= System.currentTimeMillis() + 300000L);
        } finally {
            db.close();
        }
    }

    private void network(boolean available) {
        ConnectivityManager manager = (ConnectivityManager)
                context.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkCapabilities capabilities = new NetworkCapabilities();
        if (available) {
            shadowOf(capabilities).addTransportType(NetworkCapabilities.TRANSPORT_WIFI);
        }
        shadowOf(manager).setNetworkCapabilities(manager.getActiveNetwork(), capabilities);
    }

    private void assertStarted(Class<?> service) {
        Intent started = shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService();
        assertNotNull(started);
        assertEquals(service.getName(), started.getComponent().getClassName());
    }
}
