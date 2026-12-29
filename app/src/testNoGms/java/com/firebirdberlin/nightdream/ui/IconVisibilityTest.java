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
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.wifi.WifiManager;
import android.os.Looper;
import android.view.View;

import com.firebirdberlin.nightdream.NightDreamActivity;
import com.firebirdberlin.nightdream.R;
import com.firebirdberlin.nightdream.Settings;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowNetwork;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class IconVisibilityTest {
    @Test
    public void wifiLabelTracksConnectionsWithoutWindowFocusChange() {
        Context context = RuntimeEnvironment.getApplication();
        WifiManager wifi = context.getSystemService(WifiManager.class);
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        wifi.setWifiEnabled(true);
        WifiStatusView view = new WifiStatusView(context, null);
        view.onAttachedToWindow();
        try {
            assertEquals(context.getString(R.string.wifi_status_connecting), view.getText());
            assertEquals(1, shadowOf(manager).getNetworkCallbacks().size());
            ConnectivityManager.NetworkCallback callback =
                    shadowOf(manager).getNetworkCallbacks().iterator().next();
            Network first = ShadowNetwork.newInstance(101);
            Network second = ShadowNetwork.newInstance(102);
            callback.onAvailable(first);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(context.getString(R.string.wifi_status_connected), view.getText());
            callback.onAvailable(second);
            callback.onLost(first);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(context.getString(R.string.wifi_status_connected), view.getText());
            callback.onLost(second);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(context.getString(R.string.wifi_status_connecting), view.getText());
        } finally {
            view.onDetachedFromWindow();
        }
        assertEquals(0, shadowOf(manager).getNetworkCallbacks().size());
    }

    @Test
    public void disabledIconsAreHiddenAndEnabledIconsAreVisible() {
        Context context = RuntimeEnvironment.getApplication();
        androidx.work.WorkManager.initialize(context,
                new androidx.work.Configuration.Builder().build());
        SharedPreferences preferences = context.getSharedPreferences(Settings.PREFS_KEY, 0);
        preferences.edit().putBoolean("showWeatherMenu", false)
                .putBoolean("showSmartHomeMenu", false)
                .putBoolean("showWifiStatus", false).commit();
        WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        wifi.setWifiEnabled(true);
        context.sendStickyBroadcast(new Intent(Intent.ACTION_BATTERY_CHANGED));
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(
                context.getPackageName() + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION");

        try (ActivityController<NightDreamActivity> controller =
                     Robolectric.buildActivity(NightDreamActivity.class).setup()) {
            NightDreamActivity activity = controller.get();
            activity.onWindowFocusChanged(true);
            assertEquals(View.GONE, activity.findViewById(R.id.icon_weather_forecast).getVisibility());
            assertEquals(View.GONE, activity.findViewById(R.id.torch_icon).getVisibility());
            assertEquals(View.GONE, activity.findViewById(R.id.timer_icon).getVisibility());
            assertEquals(View.GONE,
                    activity.findViewById(R.id.notification_activity_icon).getVisibility());
            assertEquals(View.GONE, activity.findViewById(R.id.wifiStatusView).getVisibility());

            preferences.edit().putBoolean("showWeatherMenu", true)
                    .putBoolean("showSmartHomeMenu", true)
                    .putBoolean("showTimerMenu", true)
                    .putBoolean("showNotificationMenu", true)
                    .putBoolean("showWifiStatus", true).commit();
            activity.onWindowFocusChanged(true);

            assertEquals(View.VISIBLE,
                    activity.findViewById(R.id.icon_weather_forecast).getVisibility());
            assertEquals(View.VISIBLE, activity.findViewById(R.id.torch_icon).getVisibility());
            assertEquals(View.VISIBLE, activity.findViewById(R.id.timer_icon).getVisibility());
            assertEquals(View.VISIBLE,
                    activity.findViewById(R.id.notification_activity_icon).getVisibility());
            assertEquals(View.VISIBLE, activity.findViewById(R.id.wifiStatusView).getVisibility());

            preferences.edit().putBoolean("showTimerMenu", false)
                    .putBoolean("showNotificationMenu", false).commit();
            activity.onWindowFocusChanged(true);
            assertEquals(View.GONE, activity.findViewById(R.id.timer_icon).getVisibility());
            assertEquals(View.GONE,
                    activity.findViewById(R.id.notification_activity_icon).getVisibility());
        }
    }

    @Test
    public void wifiIconRemainsHiddenWhenWifiIsOff() {
        Context context = RuntimeEnvironment.getApplication();
        WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        wifi.setWifiEnabled(false);
        WifiStatusView view = new WifiStatusView(context, null);

        view.setDisplayEnabled(true);

        assertEquals(View.GONE, view.getVisibility());
    }
}
