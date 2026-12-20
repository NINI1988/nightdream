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

package com.firebirdberlin.nightdream.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import com.firebirdberlin.nightdream.Config;
import com.firebirdberlin.nightdream.R;
import com.firebirdberlin.nightdream.Settings;
import com.firebirdberlin.nightdream.services.AlarmWifiService;
import com.firebirdberlin.nightdream.services.RadioStreamService;
import com.firebirdberlin.radiostreamapi.models.RadioStation;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class WebRadioWifiTest {
    @After
    public void releasePendingRequests() {
        Context context = RuntimeEnvironment.getApplication();
        AlarmWifiService.restoreAfterManualRadio(context);
        AlarmWifiService.restoreAfterAlarm(context);
    }

    @Test
    public void destroyingCurrentRadioStillSchedulesWifiShutdown() {
        Context context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences(Settings.PREFS_KEY, 0).edit().clear()
                .putBoolean("radioStreamActivateWiFi", true)
                .putString("radioStreamWifiAfterAlarm", "1").commit();
        WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        wifi.setWifiEnabled(false);
        AlarmWifiService.prepareForManualRadio(context);
        ServiceController<RadioStreamService> controller =
                Robolectric.buildService(RadioStreamService.class).create();
        RadioStreamService.streamingMode = RadioStreamService.StreamingMode.RADIO;

        controller.destroy();

        JobScheduler jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        JobInfo shutdown = jobs.getPendingJob(Config.JOB_ID_WIFI_SHUTDOWN);
        assertNotNull(shutdown);
        assertEquals(30000L, shutdown.getMinLatencyMillis());
    }

    @Test
    public void switchingStationKeepsWifiEnabledAfterThirtySeconds() {
        Context context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences(Settings.PREFS_KEY, 0).edit().clear()
                .putBoolean("radioStreamActivateWiFi", true)
                .putString("radioStreamWifiAfterAlarm", "1").commit();
        Settings settings = new Settings(context);
        RadioStation station = new RadioStation();
        station.name = "Test radio";
        station.stream = "https://example.com/radio";
        station.countryCode = "DE";
        station.favIcon = "";
        settings.persistFavoriteRadioStation(station, 0);
        settings.persistFavoriteRadioStation(station, 1);

        WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        wifi.setWifiEnabled(false);
        AlarmWifiService.prepareForManualRadio(context);
        ConnectivityManager connectivity = (ConnectivityManager)
                context.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkCapabilities capabilities = new NetworkCapabilities();
        shadowOf(capabilities).addTransportType(NetworkCapabilities.TRANSPORT_WIFI);
        shadowOf(connectivity).setNetworkCapabilities(
                connectivity.getActiveNetwork(), capabilities);
        JobScheduler jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);

        ServiceController<RadioStreamService> controller =
                Robolectric.buildService(RadioStreamService.class).create();
        RadioStreamService.isRunning = true;
        RadioStreamService.streamingMode = RadioStreamService.StreamingMode.RADIO;
        try {
            WebRadioLayout view = new WebRadioLayout(context);
            view.setActiveStation(0);
            view.findViewById(R.id.web_radio_button2).performClick();

            Intent start = shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService();
            assertNotNull(start);
            assertEquals(1, start.getIntExtra(RadioStreamService.EXTRA_RADIO_STATION_INDEX, -1));

            // Android may destroy the stopped service after the next start acquired WiFi.
            Intent stopped = shadowOf(RuntimeEnvironment.getApplication()).getNextStoppedService();
            assertNotNull(stopped);
            controller.destroy();
            controller = null;
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30));
            JobInfo shutdown = jobs.getPendingJob(Config.JOB_ID_WIFI_SHUTDOWN);
            if (shutdown != null) {
                assertEquals(30000L, shutdown.getMinLatencyMillis());
                JobParameters parameters = ReflectionHelpers.newInstance(JobParameters.class);
                ReflectionHelpers.setField(parameters, "jobId", Config.JOB_ID_WIFI_SHUTDOWN);
                Robolectric.buildService(AlarmWifiService.class).create().get()
                        .onStartJob(parameters);
            }

            assertTrue("Switching stations must keep WiFi enabled after 30 seconds",
                    wifi.isWifiEnabled());
            assertNull(jobs.getPendingJob(Config.JOB_ID_WIFI_SHUTDOWN));
        } finally {
            if (controller != null) {
                controller.destroy();
            }
            RadioStreamService.isRunning = false;
            RadioStreamService.streamingMode = RadioStreamService.StreamingMode.INACTIVE;
        }
    }
    @Test
    public void offlineClickShowsNameAndSpinnerThenPersistentTimeout() {
        WebRadioLayout view = createOfflineRadio();
        Context context = RuntimeEnvironment.getApplication();
        try {
            view.findViewById(R.id.web_radio_button1).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            TextView title = view.findViewById(R.id.web_radio_text_view);
            assertEquals("Test radio", title.getText().toString());
            assertEquals(View.VISIBLE,
                    view.findViewById(R.id.web_radio_progress_bar).getVisibility());

            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));

            assertEquals(context.getString(R.string.radio_connection_failed, "Test radio"),
                    title.getText().toString());
            assertEquals(View.GONE,
                    view.findViewById(R.id.web_radio_progress_bar).getVisibility());
            assertEquals(-1, RadioStreamService.getConnectingStationIndex());
        } finally {
            view.onDetachedFromWindow();
            RadioStreamService.stop(context);
        }
    }

    @Test
    public void secondClickCancelsWifiWaitWithoutShowingAnErrorLater() {
        WebRadioLayout view = createOfflineRadio();
        Context context = RuntimeEnvironment.getApplication();
        try {
            view.findViewById(R.id.web_radio_button1).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            view.findViewById(R.id.web_radio_button1).performClick();
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61));

            assertEquals(-1, RadioStreamService.getConnectingStationIndex());
            assertEquals(-1, RadioStreamService.getFailedStationIndex());
            assertEquals("", ((TextView) view.findViewById(R.id.web_radio_text_view))
                    .getText().toString());
            assertEquals(View.GONE,
                    view.findViewById(R.id.web_radio_progress_bar).getVisibility());
            assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
        } finally {
            view.onDetachedFromWindow();
            RadioStreamService.stop(context);
        }
    }

    @Test
    public void playbackFailureRemainsVisibleAfterServiceStops() {
        WebRadioLayout view = createOfflineRadio();
        Context context = RuntimeEnvironment.getApplication();
        ServiceController<RadioStreamService> controller =
                Robolectric.buildService(RadioStreamService.class).create();
        try {
            RadioStreamService.streamingMode = RadioStreamService.StreamingMode.RADIO;
            ReflectionHelpers.setStaticField(RadioStreamService.class, "radioStationIndex", 0);
            ReflectionHelpers.callInstanceMethod(controller.get(), "reportConnectionFailure");
            controller.destroy();
            controller = null;
            shadowOf(Looper.getMainLooper()).idle();

            assertEquals(context.getString(R.string.radio_connection_failed, "Test radio"),
                    ((TextView) view.findViewById(R.id.web_radio_text_view))
                            .getText().toString());
            assertEquals(View.GONE,
                    view.findViewById(R.id.web_radio_progress_bar).getVisibility());
        } finally {
            if (controller != null) {
                controller.destroy();
            }
            view.onDetachedFromWindow();
            RadioStreamService.stop(context);
        }
    }

    private WebRadioLayout createOfflineRadio() {
        Context context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences(Settings.PREFS_KEY, 0).edit().clear()
                .putBoolean("radioStreamActivateWiFi", true).commit();
        RadioStreamService.streamingMode = RadioStreamService.StreamingMode.INACTIVE;
        RadioStreamService.stop(context);
        ConnectivityManager connectivity = (ConnectivityManager)
                context.getSystemService(Context.CONNECTIVITY_SERVICE);
        shadowOf(connectivity).setNetworkCapabilities(
                connectivity.getActiveNetwork(), new NetworkCapabilities());
        RadioStation station = new RadioStation();
        station.name = "Test radio";
        station.stream = "https://example.com/radio";
        station.countryCode = "DE";
        station.favIcon = "";
        new Settings(context).persistFavoriteRadioStation(station, 0);
        WebRadioLayout view = new WebRadioLayout(context);
        view.onAttachedToWindow();
        return view;
    }

}

