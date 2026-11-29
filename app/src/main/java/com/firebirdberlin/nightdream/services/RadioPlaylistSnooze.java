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
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.firebirdberlin.nightdream.services;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.firebirdberlin.nightdream.BuildConfig;
import com.firebirdberlin.nightdream.Settings;
import com.firebirdberlin.nightdream.models.SimpleTime;
import com.firebirdberlin.radiostreamapi.models.FavoriteRadioStations;
import com.firebirdberlin.radiostreamapi.models.RadioStation;

import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class RadioPlaylistSnooze {
    private static final String PREFERENCES = "radioPlaylistSnoozes";

    private RadioPlaylistSnooze() {
    }

    public static int findLiveStationIndex(@NonNull FavoriteRadioStations stations,
                                          @Nullable String stream) {
        if (stream == null) return -1;
        for (int i = 0; i < FavoriteRadioStations.MAX_NUM_ENTRIES; i++) {
            RadioStation station = stations.get(i);
            if (station != null && station.playlistIntroMinutes < 0
                    && stream.equals(station.stream)) {
                return i;
            }
        }
        return -1;
    }

    static boolean prepare(@NonNull Context context, @NonNull SimpleTime alarm) {
        if (!"noGms".equals(BuildConfig.FLAVOR)) return false;
        Settings settings = new Settings(context);
        RadioStation station = settings.getFavoriteRadioStation(alarm.radioStationIndex);
        if (station == null || station.playlistIntroMinutes < 0) return false;
        int liveIndex = findLiveStationIndex(settings.getFavoriteRadioStations(), station.stream);
        if (liveIndex < 0) return true;
        alarm.radioStationIndex = liveIndex;
        return false;
    }

    static void markLiveOnly(@NonNull Context context, @NonNull SimpleTime alarm) {
        if (alarm.id < 0) return;
        SharedPreferences preferences = context.getSharedPreferences(PREFERENCES, 0);
        SharedPreferences.Editor editor = preferences.edit();
        long now = System.currentTimeMillis();
        for (Map.Entry<String, ?> entry : preferences.getAll().entrySet()) {
            if (entry.getValue() instanceof Long && (Long) entry.getValue() < now) {
                editor.remove(entry.getKey());
            }
        }
        // Alarm IDs are unique, including after a one-time alarm has been deleted.
        editor.putLong(String.valueOf(alarm.id), alarm.getMillis() + TimeUnit.HOURS.toMillis(2));
        editor.apply();
    }

    public static boolean isLiveOnly(@NonNull Context context, @Nullable SimpleTime alarm) {
        if (alarm == null || alarm.id < 0) return false;
        return context.getSharedPreferences(PREFERENCES, 0)
                .getLong(String.valueOf(alarm.id), 0) > System.currentTimeMillis();
    }
}
