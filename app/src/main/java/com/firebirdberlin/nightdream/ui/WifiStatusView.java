/*
 * NightDream
 * Copyright (C) 2025 Stefan Fruhner
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.firebirdberlin.nightdream.ui;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.drawable.Drawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.drawable.DrawableCompat;

import com.firebirdberlin.nightdream.R;

import java.util.HashSet;
import java.util.Set;

public class WifiStatusView extends TextView {
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ConnectivityManager connectivity;
    private final WifiManager wifi;
    @Nullable private WifiCallback callback;

    private class WifiCallback extends ConnectivityManager.NetworkCallback {
        private final Set<Network> networks = new HashSet<>();

        @Override
        public void onAvailable(@NonNull Network network) {
            mainHandler.post(() -> {
                if (callback != this) return;
                networks.add(network);
                setText(R.string.wifi_status_connected);
            });
        }

        @Override
        public void onLost(@NonNull Network network) {
            mainHandler.post(() -> {
                if (callback != this) return;
                networks.remove(network);
                if (networks.isEmpty()) {
                    setText(R.string.wifi_status_connecting);
                }
            });
        }
    }

    private final BroadcastReceiver wifiStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            updateStatus();
        }
    };
    private boolean receiverRegistered;
    private boolean displayEnabled = true;

    public WifiStatusView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        connectivity = context.getSystemService(ConnectivityManager.class);
        wifi = context.getApplicationContext().getSystemService(WifiManager.class);
        Drawable wifiIcon = DrawableCompat.wrap(
                getResources().getDrawable(R.drawable.ic_wifi_status, context.getTheme()));
        setCompoundDrawablesRelativeWithIntrinsicBounds(wifiIcon, null, null, null);
        setCompoundDrawablePadding((int) (4 * getResources().getDisplayMetrics().density));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        IntentFilter filter = new IntentFilter();
        filter.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        getContext().registerReceiver(wifiStateReceiver, filter);
        receiverRegistered = true;
        updateStatus();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopWatchingWifi();
        if (receiverRegistered) {
            getContext().unregisterReceiver(wifiStateReceiver);
            receiverRegistered = false;
        }
        super.onDetachedFromWindow();
    }

    public void updateStatus() {
        if (!displayEnabled || wifi == null || !wifi.isWifiEnabled()) {
            stopWatchingWifi();
            setVisibility(GONE);
            return;
        }

        if (callback == null) {
            setText(R.string.wifi_status_connecting);
            if (receiverRegistered && connectivity != null) {
                NetworkRequest request = new NetworkRequest.Builder()
                        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                        .build();
                callback = new WifiCallback();
                connectivity.registerNetworkCallback(request, callback);
            }
        }
        setVisibility(VISIBLE);
    }

    private void stopWatchingWifi() {
        if (callback != null) {
            connectivity.unregisterNetworkCallback(callback);
            callback = null;
        }
    }

    public void setDisplayEnabled(boolean enabled) {
        displayEnabled = enabled;
        updateStatus();
    }

    public void setStatusColor(int color) {
        setTextColor(color);
        Drawable[] drawables = getCompoundDrawablesRelative();
        if (drawables[0] != null) {
            DrawableCompat.setTint(drawables[0], color);
        }
    }
}
