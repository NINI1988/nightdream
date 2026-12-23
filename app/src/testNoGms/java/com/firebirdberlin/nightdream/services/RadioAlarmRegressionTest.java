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

import android.app.Service;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;

import com.firebirdberlin.nightdream.Config;
import com.firebirdberlin.nightdream.R;
import com.firebirdberlin.nightdream.Settings;
import com.firebirdberlin.nightdream.models.SimpleTime;
import com.firebirdberlin.nightdream.ui.WebRadioLayout;
import com.firebirdberlin.radiostreamapi.models.RadioStation;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class RadioAlarmRegressionTest {
    @Test
    public void detectsAdsWithUnchangedSongTitleOrExplicitAdTitle() {
        String song = "Backstreet Boys";
        String songMetadata = "StreamTitle='" + song + "';";
        assertTrue(RadioStreamService.isIcyAdvertisement(song,
                (songMetadata + "AdCreativeId='200790';").getBytes(StandardCharsets.UTF_8)));
        assertTrue(RadioStreamService.isIcyAdvertisement("Werbung", new byte[0]));
        assertFalse(RadioStreamService.isIcyAdvertisement(song,
                songMetadata.getBytes(StandardCharsets.UTF_8)));
        assertFalse(RadioStreamService.isIcyAdvertisement(song,
                (songMetadata + "AdCreativeId=' ';").getBytes(StandardCharsets.UTF_8)));
    }

    private Context context;
    private SimpleTime alarm;
    private RadioStation station;
    private ServiceController<RadioStreamService> controller;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(
                context.getPackageName() + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");
        context.getSharedPreferences(Settings.PREFS_KEY, 0).edit().clear()
                .putBoolean("radioStreamActivateWiFi", true)
                .putString("radioStreamWifiAfterAlarm", "1").commit();
        AlarmService.isRunning = false;
        RadioStreamService.isRunning = false;
        RadioStreamService.alarmIsRunning = false;
        RadioStreamService.streamingMode = RadioStreamService.StreamingMode.INACTIVE;
        station = new RadioStation();
        station.name = "Alarm playlist";
        station.countryCode = "DE";
        station.favIcon = "";
        station.stream = "https://example.invalid/radio";
        station.playlistIntroMinutes = 5;
        new Settings(context).persistFavoriteRadioStation(station, 0);
        alarm = new SimpleTime(7, 0);
        alarm.radioStationIndex = 0;
        alarm.name = "Morning alarm";
    }

    @After
    public void tearDown() {
        if (controller != null) {
            controller.destroy();
        }
        AlarmWifiService.restoreAfterAlarm(context);
        AlarmWifiService.restoreAfterManualRadio(context);
        AlarmService.isRunning = false;
        RadioStreamService.isRunning = false;
        RadioStreamService.alarmIsRunning = false;
        RadioStreamService.streamingMode = RadioStreamService.StreamingMode.INACTIVE;
    }

    @Test
    public void redeliveredManualRadioRegistersWifiBeforePlayback() {
        WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        wifi.setWifiEnabled(false);
        AlarmWifiService.prepareForManualRadio(context);
        AlarmWifiService.restoreAfterManualRadio(context);
        controller = Robolectric.buildService(RadioStreamService.class).create();
        Intent start = new Intent(context, RadioStreamService.class).setAction("start stream");
        start.putExtra(RadioStreamService.EXTRA_RADIO_STATION_INDEX, 0);

        controller.get().onStartCommand(start, Service.START_FLAG_REDELIVERY, 1);

        JobScheduler jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        assertNull("A restarted radio must cancel the old shutdown job",
                jobs.getPendingJob(Config.JOB_ID_WIFI_SHUTDOWN));
        AlarmWifiService.restoreAfterManualRadio(context);
        assertNull("Releasing a pending request must not release the running service",
                jobs.getPendingJob(Config.JOB_ID_WIFI_SHUTDOWN));
        controller.destroy();
        controller = null;
        assertNotNull(jobs.getPendingJob(Config.JOB_ID_WIFI_SHUTDOWN));
    }

    @Test
    public void redeliveredRadioAlarmRegistersWifiBeforePlayback() {
        WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        wifi.setWifiEnabled(false);
        AlarmWifiService.prepareForAlarm(context);
        AlarmWifiService.restoreAfterAlarm(context);
        controller = Robolectric.buildService(RadioStreamService.class).create();
        Intent start = new Intent(context, RadioStreamService.class).setAction("start");
        start.putExtras(alarm.toBundle());

        controller.get().onStartCommand(start, Service.START_FLAG_REDELIVERY, 1);

        JobScheduler jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        assertNull("A restarted radio alarm must cancel the old shutdown job",
                jobs.getPendingJob(Config.JOB_ID_WIFI_SHUTDOWN));
        AlarmWifiService.restoreAfterManualRadio(context);
        assertNull(jobs.getPendingJob(Config.JOB_ID_WIFI_SHUTDOWN));
        controller.destroy();
        controller = null;
        assertNotNull(jobs.getPendingJob(Config.JOB_ID_WIFI_SHUTDOWN));
    }

    @Test
    public void repeatedRadioStartDoesNotLeaveAnExtraWifiReservation() {
        WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        wifi.setWifiEnabled(false);
        controller = Robolectric.buildService(RadioStreamService.class).create();
        Intent start = new Intent(context, RadioStreamService.class).setAction("start stream");
        start.putExtra(RadioStreamService.EXTRA_RADIO_STATION_INDEX, 0);

        controller.get().onStartCommand(start, 0, 1);
        controller.get().onStartCommand(start, Service.START_FLAG_REDELIVERY, 2);
        controller.destroy();
        controller = null;

        JobScheduler jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        assertNotNull("A repeated start must not leave a second reservation behind",
                jobs.getPendingJob(Config.JOB_ID_WIFI_SHUTDOWN));
    }

    @Test
    public void redeliveredFallbackAlarmKeepsWifiUntilItsServiceStops() {
        WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        wifi.setWifiEnabled(false);
        AlarmWifiService.prepareForAlarm(context);
        AlarmWifiService.restoreAfterAlarm(context);
        ServiceController<SilentAlarmService> local =
                Robolectric.buildService(SilentAlarmService.class).create();
        Intent start = new Intent(context, SilentAlarmService.class);
        start.putExtra("start alarm", true);
        start.putExtras(alarm.toBundle());
        JobScheduler jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        try {
            local.get().onStartCommand(start, Service.START_FLAG_REDELIVERY, 1);
            local.get().onStartCommand(start, Service.START_FLAG_REDELIVERY, 2);
            assertEquals(2, local.get().playbackStarts);
            AlarmWifiService.prepareForManualRadio(context);
            AlarmWifiService.restoreAfterManualRadio(context);
            assertNull("Radio stop must not release a restarted fallback alarm",
                    jobs.getPendingJob(Config.JOB_ID_WIFI_SHUTDOWN));
        } finally {
            local.destroy();
        }
        assertNotNull(jobs.getPendingJob(Config.JOB_ID_WIFI_SHUTDOWN));
    }

    public static class SilentAlarmService extends AlarmService {
        int playbackStarts;

        @Override
        public void AlarmPlay() {
            playbackStarts++;
        }
    }

    @Test
    public void networkLostImmediatelyBeforeRadioStartStartsLocalAlarm() {
        ConnectivityManager connectivity = (ConnectivityManager)
                context.getSystemService(Context.CONNECTIVITY_SERVICE);
        shadowOf(connectivity).setNetworkCapabilities(
                connectivity.getActiveNetwork(), new NetworkCapabilities());

        RadioStreamService.start(context, alarm);

        assertLocalAlarmStarted();
    }

    @Test
    public void playlistLiveStreamEndingStartsLocalAlarm() {
        RadioStreamService service = createRunningPlaylistAlarm(true);

        deliverPlaybackState(service, Player.STATE_ENDED);
        shadowOf(Looper.getMainLooper()).idle();

        assertLocalAlarmStarted();
    }

    @Test
    public void playlistIntroEndingDoesNotStartLocalAlarm() {
        RadioStreamService service = createRunningPlaylistAlarm(false);

        deliverPlaybackState(service, Player.STATE_ENDED);
        shadowOf(Looper.getMainLooper()).idle();

        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test
    public void playlistLiveStreamBufferingForOneMinuteStartsLocalAlarm() {
        RadioStreamService service = createRunningPlaylistAlarm(true);

        // Deliver the same callback as a stream that buffers without reporting an error.
        deliverPlaybackState(service, Player.STATE_BUFFERING);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));

        assertLocalAlarmStarted();
    }

    @Test
    public void repeatedBufferingCallbacksDoNotPostponeFallback() {
        RadioStreamService service = createRunningPlaylistAlarm(true);
        deliverPlaybackState(service, Player.STATE_BUFFERING);
        for (int attempt = 0; attempt < 7; attempt++) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(4));
            deliverPlaybackState(service, Player.STATE_BUFFERING);
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3));

        assertLocalAlarmStarted();
    }

    @Test
    public void resumedPlaybackCancelsPendingFallback() {
        RadioStreamService service = createRunningPlaylistAlarm(true);
        deliverPlaybackState(service, Player.STATE_BUFFERING);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10));

        ReflectionHelpers.callInstanceMethod(service, "handlePlaybackActivity",
                ReflectionHelpers.ClassParameter.from(boolean.class, true));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));

        assertFalse(shadowOf(service).isStoppedBySelf());
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test
    public void destroyingAlarmCancelsPendingFallback() {
        RadioStreamService service = createRunningPlaylistAlarm(true);
        deliverPlaybackState(service, Player.STATE_BUFFERING);

        controller.destroy();
        controller = null;
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));

        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test
    public void stoppingAlarmCancelsFallbackAlreadyRequestedBeforeDestruction() {
        RadioStreamService service = createRunningPlaylistAlarm(true);
        ReflectionHelpers.setStaticField(RadioStreamService.class, "mRadioStreamService", service);
        deliverPlaybackState(service, Player.STATE_ENDED);

        RadioStreamService.stop(context);
        controller.destroy();
        controller = null;
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));

        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test
    public void radioAlarmWithoutPlaylistAlsoFallsBackWhenStreamEnds() {
        RadioStreamService service = createRunningPlaylistAlarm(true);
        ReflectionHelpers.setField(service, "playlistPlayback", null);

        deliverPlaybackState(service, Player.STATE_ENDED);

        assertLocalAlarmStarted();
    }

    @Test
    public void ordinaryRadioBufferingDoesNotStartAnAlarm() {
        RadioStreamService service = createRunningPlaylistAlarm(true);
        RadioStreamService.streamingMode = RadioStreamService.StreamingMode.RADIO;
        RadioStreamService.alarmIsRunning = false;

        deliverPlaybackState(service, Player.STATE_BUFFERING);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));

        assertFalse(shadowOf(service).isStoppedBySelf());
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test
    public void ordinaryRadioEndingDoesNotStartAnAlarm() {
        RadioStreamService service = createRunningPlaylistAlarm(true);
        RadioStreamService.streamingMode = RadioStreamService.StreamingMode.RADIO;
        RadioStreamService.alarmIsRunning = false;

        deliverPlaybackState(service, Player.STATE_ENDED);
        shadowOf(Looper.getMainLooper()).idle();

        assertFalse(shadowOf(service).isStoppedBySelf());
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test
    public void fallbackStartsOnlyAfterRadioCleanupAndOnlyOnce() {
        RadioStreamService service = createRunningPlaylistAlarm(true);

        deliverPlaybackState(service, Player.STATE_ENDED);
        service.onStatusCheckFinished(null);
        assertTrue(shadowOf(service).isStoppedBySelf());
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
        assertLocalAlarmStarted();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));

        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test
    public void failedStreamCheckStartsLocalAlarm() {
        RadioStreamService service = createRunningPlaylistAlarm(false);

        service.onStatusCheckFinished(null);

        assertLocalAlarmStarted();
    }

    @Test
    public void stoppingPlaylistAlarmServiceRestoresPreviouslyDisabledWifi() {
        WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        wifi.setWifiEnabled(false);
        AlarmWifiService.prepareForAlarm(context);
        createRunningPlaylistAlarm(true);

        // The radio timeout stops the service without using AlarmHandlerService.stop().
        RadioStreamService.stop(context);
        controller.destroy();
        controller = null;

        JobScheduler jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        JobInfo shutdown = jobs.getPendingJob(Config.JOB_ID_WIFI_SHUTDOWN);
        assertNotNull("Stopping the playlist alarm must schedule WiFi restoration", shutdown);
        assertEquals(30000L, shutdown.getMinLatencyMillis());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30));
        JobParameters params = ReflectionHelpers.newInstance(JobParameters.class);
        ReflectionHelpers.setField(params, "jobId", Config.JOB_ID_WIFI_SHUTDOWN);
        ServiceController<AlarmWifiService> wifiController =
                Robolectric.buildService(AlarmWifiService.class).create();
        try {
            wifiController.get().onStartJob(params);
            assertFalse("WiFi must return to its state before the alarm", wifi.isWifiEnabled());
        } finally {
            wifiController.destroy();
        }
    }

    @Test
    public void stoppingManualPlaylistThroughRadioButtonTurnsWifiOff() {
        WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        wifi.setWifiEnabled(false);
        AlarmWifiService.prepareForManualRadio(context);
        createManualPlaylist();

        stopManualPlaylistThroughRadioButton();

        assertWifiShutdownRuns(wifi);
    }

    @Test
    public void pendingAlarmKeepsWifiUntilItsOwnRequestIsReleased() {
        WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        wifi.setWifiEnabled(false);
        // A still pending alarm request must remain protected while another user stops.
        AlarmWifiService.prepareForAlarm(context);
        AlarmWifiService.prepareForManualRadio(context);
        createManualPlaylist();

        stopManualPlaylistThroughRadioButton();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));

        JobScheduler jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        assertNull(jobs.getPendingJob(Config.JOB_ID_WIFI_SHUTDOWN));
        assertTrue("An unreleased alarm owner still prevents WiFi shutdown",
                wifi.isWifiEnabled());
        AlarmWifiService.restoreAfterAlarm(context);
        assertNotNull("Releasing the pending alarm must allow shutdown",
                jobs.getPendingJob(Config.JOB_ID_WIFI_SHUTDOWN));
    }

    @Test
    public void priorAlarmServiceCleanupAllowsWifiShutdownAfterManualPlaylistStops() {
        WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        wifi.setWifiEnabled(false);
        AlarmWifiService.prepareForAlarm(context);
        createRunningPlaylistAlarm(true);
        controller.destroy();
        controller = null;

        AlarmWifiService.prepareForManualRadio(context);
        createManualPlaylist();
        stopManualPlaylistThroughRadioButton();

        assertWifiShutdownRuns(wifi);
    }

    private void createManualPlaylist() {
        RadioStreamService service = createRunningPlaylistAlarm(false);
        RadioStreamService.streamingMode = RadioStreamService.StreamingMode.RADIO;
        RadioStreamService.alarmIsRunning = false;
        RadioPlaylistPlayback playlist = ReflectionHelpers.getField(service, "playlistPlayback");
        playlist.start();
    }

    private void stopManualPlaylistThroughRadioButton() {
        WebRadioLayout view = new WebRadioLayout(context);
        view.setActiveStation(0);
        view.findViewById(R.id.web_radio_button1).performClick();
        Intent stopped = shadowOf(RuntimeEnvironment.getApplication()).getNextStoppedService();
        assertNotNull("The station button must request radio-service shutdown", stopped);
        assertEquals(RadioStreamService.class.getName(), stopped.getComponent().getClassName());
        controller.destroy();
        controller = null;
    }

    private void assertWifiShutdownRuns(WifiManager wifi) {
        JobScheduler jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        JobInfo shutdown = jobs.getPendingJob(Config.JOB_ID_WIFI_SHUTDOWN);
        assertNotNull("Stopping manual playlist playback must schedule WiFi shutdown", shutdown);
        assertEquals(30000L, shutdown.getMinLatencyMillis());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(29));
        assertTrue(wifi.isWifiEnabled());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        JobParameters params = ReflectionHelpers.newInstance(JobParameters.class);
        ReflectionHelpers.setField(params, "jobId", Config.JOB_ID_WIFI_SHUTDOWN);
        ServiceController<AlarmWifiService> wifiController =
                Robolectric.buildService(AlarmWifiService.class).create();
        try {
            wifiController.get().onStartJob(params);
            assertFalse(wifi.isWifiEnabled());
        } finally {
            wifiController.destroy();
        }
    }

    private RadioStreamService createRunningPlaylistAlarm(boolean live) {
        controller = Robolectric.buildService(RadioStreamService.class).create();
        RadioStreamService service = controller.get();
        RadioStreamService.isRunning = true;
        RadioStreamService.alarmIsRunning = true;
        RadioStreamService.streamingMode = RadioStreamService.StreamingMode.ALARM;
        ReflectionHelpers.setField(service, "alarmTime", alarm);
        ReflectionHelpers.setField(service, "settings", new Settings(context));
        ReflectionHelpers.setStaticField(RadioStreamService.class, "radioStation", station);
        ExoPlayer player = new ExoPlayer.Builder(context).build();
        RadioPlaylistPlayback playlist = new RadioPlaylistPlayback(context, player,
                new Handler(Looper.getMainLooper()), 5, station.stream, station.name);
        if (live) {
            ReflectionHelpers.setField(playlist, "step", 2);
        }
        ReflectionHelpers.setField(service, "exoPlayer", player);
        ReflectionHelpers.setField(service, "playlistPlayback", playlist);
        return service;
    }

    private void deliverPlaybackState(RadioStreamService service, int state) {
        ReflectionHelpers.callInstanceMethod(service, "handleStateChange",
                ReflectionHelpers.ClassParameter.from(int.class, state));
    }

    private void assertLocalAlarmStarted() {
        // Android destroys a service asynchronously after stopSelf(). Complete that
        // lifecycle step before checking the handoff to the local alarm service.
        if (controller != null && shadowOf(controller.get()).isStoppedBySelf()) {
            controller.destroy();
            controller = null;
        }
        Intent started = shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService();
        assertNotNull("A silent radio alarm must start the local alarm service", started);
        assertEquals(AlarmService.class.getName(), started.getComponent().getClassName());
        assertEquals(alarm.name, new SimpleTime(started.getExtras()).name);
    }
}
