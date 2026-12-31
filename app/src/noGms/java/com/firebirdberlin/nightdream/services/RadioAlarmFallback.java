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
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import androidx.annotation.Nullable;

import com.firebirdberlin.nightdream.Settings;
import com.firebirdberlin.nightdream.Utility;
import com.firebirdberlin.nightdream.models.SimpleTime;

import java.io.IOException;
import java.util.concurrent.ExecutorService;

/** Plays the local tone without another service start or the failed radio decoder. */
final class RadioAlarmFallback {
    private static final String TAG = RadioAlarmFallback.class.getSimpleName();
    // A pending load must still deliver its player for release after close() cancels timers.
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Handler timers = new Handler(Looper.getMainLooper());
    private final Context context;
    private final Settings settings;
    private final ExecutorService loader;
    private MediaPlayer player;
    private boolean closed;
    private int volumePercent;

    RadioAlarmFallback(Context context, Settings settings, ExecutorService loader) {
        this.context = context.getApplicationContext();
        this.settings = settings;
        this.loader = loader;
    }

    void start(@Nullable SimpleTime alarm) {
        Uri selected = alarm == null || Utility.isEmpty(alarm.soundUri)
                ? Utility.getDefaultAlarmToneUri() : Uri.parse(alarm.soundUri);
        load(selected);
    }

    private void load(Uri tone) {
        loader.execute(() -> {
            MediaPlayer prepared = prepare(tone);
            main.post(() -> onLoaded(prepared, tone));
        });
    }

    @Nullable
    private MediaPlayer prepare(Uri tone) {
        MediaPlayer candidate = null;
        try {
            candidate = new MediaPlayer();
            candidate.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            candidate.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK);
            candidate.setDataSource(context, tone);
            candidate.prepare();
            return candidate;
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "Cannot prepare local alarm", e);
            if (candidate != null) {
                candidate.release();
            }
            return null;
        }
    }

    private void onLoaded(@Nullable MediaPlayer prepared, Uri tone) {
        if (closed) {
            if (prepared != null) {
                prepared.release();
            }
            return;
        }
        if (prepared == null) {
            retry(tone);
            return;
        }
        player = prepared;
        player.setOnErrorListener((failed, what, extra) -> {
            if (player == failed) {
                Log.e(TAG, "Local alarm playback failed: " + what + ", " + extra);
                retry(tone);
            }
            return true;
        });
        try {
            player.setLooping(true);
            volumePercent = settings.alarmFadeIn ? 1 : 100;
            updateVolume();
            player.start();
            timers.postDelayed(this::fadeOut, settings.autoSnoozeTimeInMillis);
        } catch (IllegalStateException e) {
            Log.e(TAG, "Cannot start local alarm", e);
            retry(tone);
        }
    }

    private void retry(Uri failedTone) {
        releasePlayer();
        Uri systemTone = Utility.getDefaultAlarmToneUri();
        if (systemTone.equals(failedTone)) {
            timers.postDelayed(() -> load(systemTone), 10000);
        } else {
            load(systemTone);
        }
    }

    private void updateVolume() {
        float volume = volumePercent / 100f;
        player.setVolume(volume, volume);
        int maximum = settings.getAlarmMaxVolumePercent();
        if (volumePercent < maximum) {
            timers.postDelayed(() -> {
                volumePercent++;
                updateVolume();
            }, settings.alarmFadeInDurationSeconds * 1000L / maximum);
        }
    }

    private void fadeOut() {
        timers.removeCallbacksAndMessages(null);
        if (--volumePercent <= 0) {
            AlarmHandlerService.autoSnooze(context);
            return;
        }
        float volume = volumePercent / 100f;
        player.setVolume(volume, volume);
        timers.postDelayed(this::fadeOut, 10000L / settings.getAlarmMaxVolumePercent());
    }

    private void releasePlayer() {
        timers.removeCallbacksAndMessages(null);
        if (player != null) {
            player.release();
            player = null;
        }
    }

    void close() {
        closed = true;
        releasePlayer();
    }
}
