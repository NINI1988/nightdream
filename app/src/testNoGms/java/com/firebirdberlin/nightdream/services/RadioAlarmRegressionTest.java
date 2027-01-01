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
import android.app.ForegroundServiceStartNotAllowedException;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.Service;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;

import com.firebirdberlin.nightdream.AlarmTestFixtures;
import com.firebirdberlin.nightdream.Config;
import com.firebirdberlin.nightdream.R;
import com.firebirdberlin.nightdream.Settings;
import com.firebirdberlin.nightdream.Utility;
import com.firebirdberlin.nightdream.models.SimpleTime;
import com.firebirdberlin.nightdream.ui.WebRadioLayout;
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
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowMediaPlayer;
import org.robolectric.shadows.util.DataSource;
import org.robolectric.util.ReflectionHelpers;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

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
    private final List<MediaPlayer> localPlayers = new ArrayList<>();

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
        AlarmHandlerService.cancel(context);
        AlarmHandlerService.setCurrentlyActiveAlarm(null);
        AlarmTestFixtures.clearAlarmDatabase(context);
        AlarmClockViewModel.setNextAlarm(null);
        shadowOf(Looper.getMainLooper()).idle();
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
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(context,
                Utility.getDefaultAlarmToneUri()), new ShadowMediaPlayer.MediaInfo(60000, 0));
        ShadowMediaPlayer.setCreateListener((player, shadow) -> localPlayers.add(player));
    }

    @After
    public void tearDown() {
        ShadowMediaPlayer.setCreateListener(null);
        AlarmHandlerService.setCurrentlyActiveAlarm(null);
        if (controller != null) {
            controller.destroy();
        }
        AlarmWifiService.restoreAfterAlarm(context);
        AlarmWifiService.restoreAfterManualRadio(context);
        AlarmService.isRunning = false;
        RadioStreamService.isRunning = false;
        RadioStreamService.alarmIsRunning = false;
        RadioStreamService.streamingMode = RadioStreamService.StreamingMode.INACTIVE;
        AlarmHandlerService.cancel(context);
        AlarmTestFixtures.clearAlarmDatabase(context);
        AlarmClockViewModel.setNextAlarm(null);
        shadowOf(Looper.getMainLooper()).idle();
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
    @org.robolectric.annotation.Config(sdk = 31)
    public void redeliveredAlarmStartsLocalToneWithoutTryingRadio() {
        assertRedeliveredAlarmStartsLocalTone(false);
    }

    @Test
    @org.robolectric.annotation.Config(sdk = 31)
    public void redeliveredAlarmKeepsLocalToneWhenForegroundUpdatesAreDenied() {
        assertRedeliveredAlarmStartsLocalTone(true);
    }

    private void assertRedeliveredAlarmStartsLocalTone(boolean denyForegroundUpdates) {
        ServiceController<RestrictedRadioService> restarted =
                Robolectric.buildService(RestrictedRadioService.class).create();
        RestrictedRadioService service = restarted.get();
        ReflectionHelpers.setStaticField(RadioStreamService.class, "mRadioStreamService", service);
        Intent start = new Intent(context, RadioStreamService.class).setAction("start");
        alarm.autoStopAtMillis = System.currentTimeMillis() + 600000L;
        start.putExtras(alarm.toBundle());
        try {
            assertNotNull(shadowOf(service).getLastForegroundNotification());
            if (denyForegroundUpdates) {
                shadowOf(service).setThrowInStartForeground(
                        new ForegroundServiceStartNotAllowedException("Update denied"));
            }
            assertEquals(Service.START_REDELIVER_INTENT,
                    service.onStartCommand(start, Service.START_FLAG_REDELIVERY, 1));
            SimpleTime active = AlarmHandlerService.getCurrentlyActiveAlarm();
            assertNotNull(active);
            assertEquals(alarm.autoStopAtMillis, active.autoStopAtMillis);
            assertEquals(0, service.radioStartAttempts);
            assertNull(ReflectionHelpers.getField(service, "exoPlayer"));
            awaitLocalPreparation(service);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(1, localPlayers.size());
            assertTrue(localPlayers.get(0).isPlaying());
            assertTrue(shadowOf(localPlayers.get(0)).getLeftVolume() > 0f);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31));
            assertTrue("Local alarm must keep playing after 31 seconds",
                    localPlayers.get(0).isPlaying());
            assertEquals(0, service.radioStartAttempts);
        } finally {
            restarted.destroy();
        }
    }

    public static class RestrictedRadioService extends RadioStreamService {
        boolean localAlarmDenied;
        int radioStartAttempts;

        @Override
        public void onPlaylistRequestFinished(com.firebirdberlin.radiostreamapi.models.PlaylistInfo result) {
            radioStartAttempts++;
            super.onPlaylistRequestFinished(result);
        }

        @Override
        @Nullable
        public ComponentName startForegroundService(@NonNull Intent intent) {
            if (new ComponentName(this, AlarmService.class).equals(intent.getComponent())) {
                localAlarmDenied = true;
                throw new ForegroundServiceStartNotAllowedException("Local alarm denied");
            }
            return super.startForegroundService(intent);
        }
    }

    @Test
    public void redeliveryAfterAutoStopDoesNotRestartPlayback() {
        controller = Robolectric.buildService(RadioStreamService.class).create();
        alarm.autoStopAtMillis = System.currentTimeMillis() - 1;
        Intent start = new Intent(context, RadioStreamService.class).setAction("start");
        start.putExtras(alarm.toBundle());
        int result = controller.get().onStartCommand(start, Service.START_FLAG_REDELIVERY, 1);
        assertEquals(Service.START_NOT_STICKY, result);
        assertTrue(shadowOf(controller.get()).isStoppedBySelf());
        assertFalse(AlarmHandlerService.alarmIsRunning());
        assertNull(AlarmHandlerService.getCurrentlyActiveAlarm());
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

        Intent started = shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService();
        assertNotNull(started);
        assertEquals(AlarmService.class.getName(), started.getComponent().getClassName());
        assertEquals(alarm.name, new SimpleTime(started.getExtras()).name);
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

        assertTrue(localPlayers.isEmpty());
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
        deliverPlaybackState(service, Player.STATE_ENDED);

        RadioStreamService.stop(context);
        awaitLocalPreparation(service);
        controller.destroy();
        controller = null;
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));

        assertEquals(1, localPlayers.size());
        assertEquals(ShadowMediaPlayer.State.END, shadowOf(localPlayers.get(0)).getState());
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
        assertTrue(localPlayers.isEmpty());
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
        assertTrue(localPlayers.isEmpty());
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test
    public void fallbackStartsOnlyAfterRadioCleanupAndOnlyOnce() {
        RadioStreamService service = createRunningPlaylistAlarm(true);

        deliverPlaybackState(service, Player.STATE_ENDED);
        service.onStatusCheckFinished(null);
        assertLocalAlarmStarted();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));

        assertEquals(1, localPlayers.size());
        assertTrue(localPlayers.get(0).isPlaying());
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test
    public void localFallbackUsesSelectedToneAndReleasesItOnStop() {
        alarm.soundUri = "content://test/selected";
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(context, Uri.parse(alarm.soundUri)),
                new ShadowMediaPlayer.MediaInfo(60000, 0));
        RadioStreamService service = createRunningPlaylistAlarm(true);
        AudioManager audio = context.getSystemService(AudioManager.class);
        int originalVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM);
        service.onPlaylistRequestFinished(null);
        assertLocalAlarmStarted();
        MediaPlayer player = localPlayers.get(0);
        assertEquals(DataSource.toDataSource(context, Uri.parse(alarm.soundUri)),
                shadowOf(player).getDataSource());
        controller.destroy();
        controller = null;
        assertEquals(ShadowMediaPlayer.State.END, shadowOf(player).getState());
        assertEquals(originalVolume, audio.getStreamVolume(AudioManager.STREAM_ALARM));
        assertFalse(AlarmHandlerService.alarmIsRunning());
    }

    @Test
    public void missingSelectedTonePlaysSystemAlarmWithoutStartingAnotherService() {
        alarm.soundUri = "content://test/missing";
        ShadowMediaPlayer.addException(DataSource.toDataSource(context, Uri.parse(alarm.soundUri)),
                new IOException("Missing tone"));
        RadioStreamService service = createRunningPlaylistAlarm(true);
        service.onStatusCheckFinished(null);
        awaitLocalPreparation(service);
        shadowOf(Looper.getMainLooper()).idle();
        awaitLocalPreparation(service);
        shadowOf(Looper.getMainLooper()).idle();

        assertEquals(2, localPlayers.size());
        assertEquals(ShadowMediaPlayer.State.END, shadowOf(localPlayers.get(0)).getState());
        assertTrue(localPlayers.get(1).isPlaying());
        assertEquals(Utility.getDefaultAlarmToneUri(),
                shadowOf(localPlayers.get(1)).getSourceUri());
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test
    public void dismissWithKeepRadioEnabledStopsTheLocalTone() {
        RadioStreamService service = createRunningPlaylistAlarm(true);
        AlarmHandlerService.setCurrentlyActiveAlarm(alarm);
        service.onStatusCheckFinished(null);
        assertLocalAlarmStarted();

        AlarmHandlerService.stop(context, true);

        assertEquals(ShadowMediaPlayer.State.END, shadowOf(localPlayers.get(0)).getState());
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
        assertNull(AlarmHandlerService.getCurrentlyActiveAlarm());
    }

    @Test
    public void snoozingLocalFallbackReleasesPlayerAndSchedulesNextAlarm() {
        RadioStreamService service = createRunningPlaylistAlarm(true);
        AlarmHandlerService.setCurrentlyActiveAlarm(alarm);
        service.onStatusCheckFinished(null);
        assertLocalAlarmStarted();

        AlarmHandlerService.snooze(context);

        assertEquals(ShadowMediaPlayer.State.END, shadowOf(localPlayers.get(0)).getState());
        assertNotNull(context.getSystemService(AlarmManager.class).getNextAlarmClock());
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
        ReflectionHelpers.setStaticField(RadioStreamService.class, "mRadioStreamService", service);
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

    private void awaitLocalPreparation(RadioStreamService service) {
        ExecutorService loader = ReflectionHelpers.getField(service, "alarmLoader");
        try {
            loader.submit(() -> null).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError("Local alarm preparation failed", e);
        }
    }

    private void assertLocalAlarmStarted() {
        RadioStreamService service = controller.get();
        assertFalse(shadowOf(service).isStoppedBySelf());
        assertFalse(shadowOf(service).isForegroundStopped());
        assertNull(ReflectionHelpers.getField(service, "exoPlayer"));
        assertTrue(AlarmHandlerService.alarmIsRunning());
        awaitLocalPreparation(service);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        assertEquals(1, localPlayers.size());
        MediaPlayer player = localPlayers.get(0);
        assertTrue(player.isPlaying());
        assertTrue(shadowOf(player).getLeftVolume() > 0f);
        assertEquals(AudioAttributes.USAGE_ALARM, shadowOf(player).getAudioAttributes().getUsage());
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }
}
