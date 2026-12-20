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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlarmManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Looper;

import com.firebirdberlin.nightdream.DataSource;
import com.firebirdberlin.nightdream.Settings;
import com.firebirdberlin.nightdream.events.AppEventBus;
import com.firebirdberlin.nightdream.events.OnAlarmStarted;
import com.firebirdberlin.nightdream.models.SimpleTime;
import com.firebirdberlin.radiostreamapi.models.RadioStation;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AlarmHandlerReliabilityTest {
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
        AppEventBus.postSticky(new OnAlarmStarted(alarm));
    }

    @After
    public void tearDown() {
        AlarmHandlerService.cancel(context);
        AlarmWifiService.restoreAfterAlarm(context);
        AlarmWifiService.restoreAfterManualRadio(context);
        AppEventBus.removeStickyEvent(OnAlarmStarted.class);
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
        AppEventBus.postSticky(new OnAlarmStarted(newer));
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
        AppEventBus.postSticky(new OnAlarmStarted(next));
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
