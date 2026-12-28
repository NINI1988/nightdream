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
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.Instrumentation;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import androidx.core.content.ContextCompat;
import androidx.media3.common.Player;
import androidx.test.platform.app.InstrumentationRegistry;

import com.firebirdberlin.nightdream.NightDreamActivity;
import com.firebirdberlin.nightdream.Settings;
import com.firebirdberlin.nightdream.Utility;
import com.firebirdberlin.nightdream.models.SimpleTime;
import com.firebirdberlin.radiostreamapi.models.RadioStation;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/** Run through scripts/Test-AlarmWifiRestart.ps1; preparation is killed by that host script. */
public class AlarmWifiRestartDeviceTest {
    private static final String TAG = AlarmWifiRestartDeviceTest.class.getSimpleName();
    private static final String TEST_STATE = "alarm-wifi-restart-test";
    private static final int RADIO_PORT = 18765;
    private Instrumentation instrumentation;
    private Context context;
    private SharedPreferences preferences;
    private SharedPreferences testState;
    private WifiManager wifi;
    private LocalRadioServer server;
    private Activity activity;

    @Before
    public void setUp() throws IOException {
        instrumentation = InstrumentationRegistry.getInstrumentation();
        context = instrumentation.getTargetContext();
        assertTrue("Only run against the isolated alarmtests installation",
                context.getPackageName().endsWith(".alarmtests"));
        assertTrue("Use the host script to coordinate the real process restart",
                "true".equals(InstrumentationRegistry.getArguments().getString("hostRestartTest")));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Keep newer WiFi and audio restrictions out of this legacy lifecycle regression.
            instrumentation.getUiAutomation().adoptShellPermissionIdentity(
                    "android.permission.NETWORK_SETTINGS",
                    "android.permission.MODIFY_AUDIO_SETTINGS_PRIVILEGED",
                    "android.permission.MODIFY_AUDIO_ROUTING");
        }
        preferences = context.getSharedPreferences(Settings.PREFS_KEY, 0);
        testState = context.getSharedPreferences(TEST_STATE, 0);
        wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        server = new LocalRadioServer();
        // Include normal app startup, including notification channels and alarm rescheduling.
        activity = instrumentation.startActivitySync(new Intent(context, NightDreamActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        instrumentation.waitForIdleSync();
    }

    @Test
    public void prepareAlarmForAbruptRestart() throws Exception {
        startScheduledRadioAlarm();
        assertFalse("Running ownership must not be persisted",
                preferences.contains("alarmWifiActive"));
        assertNoShutdownRequested();
        testState.edit().putInt("alarmProcess", Process.myPid()).commit();
        File marker = new File(context.getFilesDir(), "alarm-restart-ready.txt");
        try (FileOutputStream output = new FileOutputStream(marker)) {
            output.write(Integer.toString(Process.myPid()).getBytes(StandardCharsets.US_ASCII));
            output.getFD().sync();
        }
        Log.i(TAG, "Real alarm is playing; host may kill process " + Process.myPid());
        // Keep playback and its server alive until the host kills this process without cleanup.
        new CountDownLatch(1).await(120, TimeUnit.SECONDS);
        throw new AssertionError("Host did not kill the prepared alarm process");
    }

    @Test
    public void radioAfterAbruptRestartSchedulesWifiShutdown() {
        assertNotEquals("The alarm and radio phases must run in different processes",
                testState.getInt("alarmProcess", -1), Process.myPid());
        assertTrue("The preparation phase must have run", testState.contains("alarmProcess"));
        assertFalse(AlarmHandlerService.alarmIsRunning());
        Log.i(TAG, "After restart: alarmWifiActive="
                + preferences.getBoolean("alarmWifiActive", false));
        startAndStopRadioThenVerifyShutdownRequest();
    }

    @Test
    public void orderlyAlarmStopThenRadioSchedulesWifiShutdown() throws Exception {
        startScheduledRadioAlarm();
        instrumentation.runOnMainSync(() -> AlarmHandlerService.stop(context));
        await("Alarm service did not stop", () -> !RadioStreamService.isRunning, 10000L);
        assertFalse(preferences.getBoolean("alarmWifiActive", false));
        startAndStopRadioThenVerifyShutdownRequest();
    }

    @Test
    public void orderlyAlarmStopThenReopenedAppAndRadioSchedulesWifiShutdown() {
        startScheduledRadioAlarm();
        instrumentation.runOnMainSync(() -> AlarmHandlerService.stop(context));
        await("Alarm service did not stop", () -> !RadioStreamService.isRunning, 10000L);
        reopenActivity();
        startAndStopRadioThenVerifyShutdownRequest();
    }

    @Test
    public void backgroundAlarmKeepsWifiAcrossActivityRestart() {
        startScheduledRadioAlarm();
        reopenActivity();
        await("The background alarm must continue playing", this::isPlayerPlaying, 10000L);
        assertEquals(RadioStreamService.StreamingMode.ALARM, RadioStreamService.streamingMode);
        assertNoShutdownRequested();
    }

    @Test
    public void backgroundRadioKeepsWifiAcrossActivityRestart() {
        startScheduledRadioAlarm();
        instrumentation.runOnMainSync(() -> AlarmHandlerService.stop(context));
        await("Alarm service did not stop", () -> !RadioStreamService.isRunning, 10000L);
        instrumentation.runOnMainSync(() -> RadioStreamService.startManualRadioStream(context, 0));
        await("Manual radio did not play", this::isPlayerPlaying, 30000L);
        reopenActivity();
        await("The background radio must continue playing", this::isPlayerPlaying, 10000L);
        assertEquals(RadioStreamService.StreamingMode.RADIO, RadioStreamService.streamingMode);
        assertNoShutdownRequested();
        instrumentation.runOnMainSync(() -> RadioStreamService.stop(context));
        await("Radio did not stop", () -> !RadioStreamService.isRunning, 10000L);
        assertShutdownRequested();
    }

    private void reopenActivity() {
        int originalProcess = Process.myPid();
        Activity previous = activity;
        instrumentation.runOnMainSync(previous::finish);
        await("The old activity did not close", previous::isDestroyed, 10000L);
        activity = instrumentation.startActivitySync(new Intent(context, NightDreamActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        instrumentation.waitForIdleSync();
        assertEquals("Closing the activity must not kill the service process",
                originalProcess, Process.myPid());
    }

    private void assertNoShutdownRequested() {
        JobScheduler jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        assertNull("Background playback must keep its WiFi reservation",
                jobs.getPendingJob(com.firebirdberlin.nightdream.Config.JOB_ID_WIFI_SHUTDOWN));
    }

    @Test
    public void oneMinuteRadioSnoozeKeepsWifi() {
        verifyRadioSnooze(1);
    }

    @Test
    public void fourMinuteRadioSnoozeKeepsWifi() {
        verifyRadioSnooze(4);
    }

    private void verifyRadioSnooze(int minutes) {
        preferences.edit().putInt("snoozeTimeInMinutes", minutes).commit();
        startScheduledRadioAlarm();
        AtomicBoolean interrupted = new AtomicBoolean();
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null) return;
                int state = intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, -1);
                if (state == WifiManager.WIFI_STATE_DISABLING
                        || state == WifiManager.WIFI_STATE_DISABLED) {
                    interrupted.set(true);
                }
            }
        };
        ContextCompat.registerReceiver(context, receiver,
                new IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION),
                ContextCompat.RECEIVER_EXPORTED);
        try {
            long start = System.currentTimeMillis();
            instrumentation.runOnMainSync(() -> AlarmHandlerService.snooze(context));
            await("Radio did not stop for snooze", () -> !RadioStreamService.isRunning, 10000L);
            AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            assertNotNull(alarms.getNextAlarmClock());
            long trigger = alarms.getNextAlarmClock().getTriggerTime();
            assertEquals(start + minutes * 60000L, trigger, 3000L);
            while (System.currentTimeMillis() < trigger - 1000L) {
                if (!wifi.isWifiEnabled()) {
                    interrupted.set(true);
                }
                assertFalse("Radio resumed early", RadioStreamService.alarmIsRunning);
                SystemClock.sleep(250L);
            }
            await("Snoozed radio did not resume, WiFi interrupted=" + interrupted.get(),
                    () -> RadioStreamService.streamingMode == RadioStreamService.StreamingMode.ALARM
                            && isPlayerPlaying(), 45000L);
            assertFalse("WiFi disconnected during snooze", interrupted.get());
            assertTrue(wifi.isWifiEnabled());
        } finally {
            context.unregisterReceiver(receiver);
        }
    }

    private void startScheduledRadioAlarm() {
        AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        testState.edit().putBoolean("wifiInitiallyEnabled", wifi.isWifiEnabled())
                .putInt("alarmVolume", audio.getStreamVolume(AudioManager.STREAM_ALARM))
                .putInt("musicVolume", audio.getStreamVolume(AudioManager.STREAM_MUSIC)).commit();
        assertTrue("Start with a connected WiFi network", wifi.isWifiEnabled());
        await("A real network is required by the radio start path",
                () -> Utility.hasNetworkConnection(context), 30000L);
        preferences.edit().putBoolean("radioStreamActivateWiFi", true)
                .putString("radioStreamWifiAfterAlarm", "0")
                .putInt("alarmVolume", 1).putBoolean("alarmFadeIn", false).commit();
        RadioStation station = new RadioStation();
        station.name = "Silent local test radio";
        station.stream = "http://127.0.0.1:" + RADIO_PORT + "/silence.wav";
        station.countryCode = "DE";
        station.favIcon = "";
        new Settings(context).persistFavoriteRadioStation(station, 0);
        SimpleTime alarm = new SimpleTime(System.currentTimeMillis() + 12000L);
        alarm.isActive = true;
        alarm.radioStationIndex = 0;
        alarm.name = "WiFi restart regression";
        // Keep a future radio alarm in the database, as in a daily bedside-clock setup.
        for (int day = Calendar.SUNDAY; day <= Calendar.SATURDAY; day++) {
            alarm.addRecurringDay(day);
        }
        AlarmHandlerService.set(context, alarm);
        await("Scheduled radio alarm did not actually play", () ->
                RadioStreamService.streamingMode == RadioStreamService.StreamingMode.ALARM
                        && isPlayerPlaying(), 45000L);
        Log.i(TAG, "Scheduled alarm is playing, alarmWifiActive="
                + preferences.getBoolean("alarmWifiActive", false));
    }

    private void startAndStopRadioThenVerifyShutdownRequest() {
        await("No real network after restarting the app",
                () -> Utility.hasNetworkConnection(context), 30000L);
        instrumentation.runOnMainSync(() -> RadioStreamService.startManualRadioStream(context, 0));
        await("Manual radio did not actually play", () ->
                RadioStreamService.streamingMode == RadioStreamService.StreamingMode.RADIO
                        && isPlayerPlaying(), 30000L);
        instrumentation.runOnMainSync(() -> RadioStreamService.stop(context));
        await("Radio service did not stop", () -> !RadioStreamService.isRunning, 10000L);
        Log.i(TAG, "Radio stopped: alarmWifiActive="
                + preferences.getBoolean("alarmWifiActive", false)
                + ", manualRadioWifiActive="
                + preferences.getBoolean("manualRadioWifiActive", false));
        assertShutdownRequested();
    }

    private void assertShutdownRequested() {
        // Verify the app's shutdown request independently of OS scheduling and WiFi hardware.
        JobScheduler jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        JobInfo shutdown = jobs.getPendingJob(
                com.firebirdberlin.nightdream.Config.JOB_ID_WIFI_SHUTDOWN);
        assertNotNull("No WiFi shutdown requested after radio stop; alarmWifiActive="
                + preferences.getBoolean("alarmWifiActive", false), shutdown);
        assertEquals(30000L, shutdown.getMinLatencyMillis());
    }

    private boolean isPlayerPlaying() {
        RadioStreamService service = RadioStreamService.mRadioStreamService;
        if (service == null) return false;
        try {
            Field field = RadioStreamService.class.getDeclaredField("exoPlayer");
            field.setAccessible(true);
            Player player = (Player) field.get(service);
            return player != null && player.isPlaying();
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Cannot inspect actual player state", exception);
        }
    }

    private void await(String message, BooleanSupplier condition, long timeoutMillis) {
        long deadline = SystemClock.elapsedRealtime() + timeoutMillis;
        AtomicBoolean completed = new AtomicBoolean();
        do {
            instrumentation.runOnMainSync(() -> completed.set(condition.getAsBoolean()));
            if (completed.get()) return;
            SystemClock.sleep(100L);
        } while (SystemClock.elapsedRealtime() < deadline);
        assertTrue(message, completed.get());
    }

    @After
    public void cleanUp() throws IOException {
        if (preferences == null) return;
        instrumentation.runOnMainSync(() -> {
            AlarmHandlerService.stop(context);
            RadioStreamService.stop(context);
        });
        JobScheduler jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        jobs.cancelAll();
        AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (testState.contains("alarmVolume")) {
            audio.setStreamVolume(AudioManager.STREAM_ALARM, testState.getInt("alarmVolume", 1), 0);
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, testState.getInt("musicVolume", 1), 0);
            wifi.setWifiEnabled(testState.getBoolean("wifiInitiallyEnabled", true));
        }
        if (server != null) {
            server.close();
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            instrumentation.getUiAutomation().dropShellPermissionIdentity();
        }
    }

    private static final class LocalRadioServer implements AutoCloseable {
        // Status probes can keep their HTTP connections open alongside both player requests.
        private final ExecutorService executor = Executors.newFixedThreadPool(6);
        private final List<Socket> clients = new ArrayList<>();
        private final ServerSocket listener;

        LocalRadioServer() throws IOException {
            listener = new ServerSocket(RADIO_PORT, 4, InetAddress.getByName("127.0.0.1"));
            executor.execute(() -> {
                while (!listener.isClosed()) {
                    try {
                        Socket client = listener.accept();
                        synchronized (clients) {
                            clients.add(client);
                        }
                        executor.execute(() -> serve(client));
                    } catch (IOException exception) {
                        if (!listener.isClosed()) {
                            Log.e(TAG, "Local radio accept failed", exception);
                        }
                    }
                }
            });
        }

        private void serve(Socket client) {
            try (Socket socket = client) {
                socket.setSoTimeout(5000);
                BufferedReader request = new BufferedReader(new InputStreamReader(
                        socket.getInputStream(), StandardCharsets.US_ASCII));
                while (!Utility.isEmpty(request.readLine())) {
                    // Consume HTTP headers before writing the silent audio response.
                }
                int dataLength = 8000 * 2 * 300;
                OutputStream output = socket.getOutputStream();
                output.write(("HTTP/1.1 200 OK\r\nContent-Type: audio/wav\r\nContent-Length: "
                        + (44 + dataLength) + "\r\nConnection: close\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
                ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
                header.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + dataLength);
                header.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16);
                header.putShort((short) 1).putShort((short) 1).putInt(8000).putInt(16000);
                header.putShort((short) 2).putShort((short) 16);
                header.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(dataLength);
                output.write(header.array());
                byte[] silence = new byte[1600];
                for (int sent = 0; sent < dataLength; sent += silence.length) {
                    output.write(silence);
                    output.flush();
                    Thread.sleep(100L);
                }
            } catch (IOException exception) {
                Log.d(TAG, "Local radio client disconnected: " + exception.getMessage());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public void close() throws IOException {
            listener.close();
            executor.shutdownNow();
            synchronized (clients) {
                for (Socket client : clients) {
                    client.close();
                }
            }
        }
    }
}
