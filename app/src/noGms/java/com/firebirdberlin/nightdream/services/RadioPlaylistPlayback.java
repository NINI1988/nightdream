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

import android.content.Context;
import android.os.Handler;
import android.os.SystemClock;
import android.widget.Toast;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;

import com.firebirdberlin.nightdream.R;
import com.firebirdberlin.radiostreamapi.AntenneMuensterPlaylist;

/** Keeps one player, audio focus, volume and sleep/alarm timers across all playlist steps. */
final class RadioPlaylistPlayback implements Player.Listener {
    private static final int INTRO = 0;
    private static final int NEWS = 1;
    private static final int LIVE = 2;
    private final Context context;
    private final ExoPlayer player;
    private final Handler handler;
    private final String liveUrl;
    private final String stationName;
    private int step = INTRO;
    private long remainingIntroMillis;
    private long introStartedAt = -1;
    private boolean closed;
    private int generation;
    private int failedGeneration;
    private final Runnable skipFailedEpisode = () -> {
        if (!closed && generation == failedGeneration) {
            skipUnavailable();
        }
    };
    private final Runnable introFinished = () -> {
        remainingIntroMillis = 0;
        advance();
    };
    private final Runnable episodeTimeout = () -> {
        if (step == NEWS) {
            skipUnavailable();
        }
    };

    RadioPlaylistPlayback(Context context, ExoPlayer player, Handler handler, int minutes,
                          String liveUrl, String stationName) {
        this.context = context.getApplicationContext();
        this.player = player;
        this.handler = handler;
        this.liveUrl = liveUrl;
        this.stationName = stationName;
        remainingIntroMillis = Math.max(0, Math.min(180, minutes)) * 60000L;
    }

    void start() {
        player.addListener(this);
        if (remainingIntroMillis == 0) {
            advance();
        } else {
            onIsPlayingChanged(player.isPlaying());
        }
    }

    @Override
    public void onIsPlayingChanged(boolean isPlaying) {
        if (closed || step != INTRO) return;
        handler.removeCallbacks(introFinished);
        if (introStartedAt >= 0) {
            remainingIntroMillis = Math.max(0, remainingIntroMillis
                    - (SystemClock.elapsedRealtime() - introStartedAt));
            introStartedAt = -1;
        }
        if (isPlaying) {
            introStartedAt = SystemClock.elapsedRealtime();
            handler.postDelayed(introFinished, remainingIntroMillis);
        }
    }

    @Override
    public void onPlaybackStateChanged(int state) {
        if (closed) return;
        updateBufferTimeout();
        if (state == Player.STATE_ENDED && step < LIVE) {
            advance();
        }
    }

    @Override
    public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
        updateBufferTimeout();
    }

    private void updateBufferTimeout() {
        handler.removeCallbacks(episodeTimeout);
        if (!closed && step > INTRO && step < LIVE
                && player.getPlayWhenReady() && player.getPlaybackState() != Player.STATE_READY
                && player.getPlaybackState() != Player.STATE_ENDED) {
            handler.postDelayed(episodeTimeout, 20000L);
        }
    }

    boolean isPlayingLiveRadio() {
        return step == LIVE;
    }

    boolean handleError() {
        if (closed || step == LIVE) return false;
        // Run after ExoPlayer has finished dispatching the error for the failed media item.
        failedGeneration = generation;
        handler.removeCallbacks(skipFailedEpisode);
        handler.post(skipFailedEpisode);
        return true;
    }

    private void skipUnavailable() {
        Toast.makeText(context, R.string.radio_playlist_skipped, Toast.LENGTH_SHORT).show();
        advance();
    }

    private void advance() {
        if (closed) return;
        handler.removeCallbacks(introFinished);
        handler.removeCallbacks(episodeTimeout);
        generation++;
        step++;
        if (step == NEWS) {
            play(AntenneMuensterPlaylist.NEWS_URL,
                    context.getString(R.string.radio_playlist_news));
        } else if (step == LIVE) {
            play(liveUrl, stationName);
        }
    }

    private void play(String url, String title) {
        if (closed) return;
        MediaMetadata metadata = new MediaMetadata.Builder().setTitle(title).build();
        player.setMediaItem(new MediaItem.Builder().setUri(url).setMediaMetadata(metadata).build());
        player.prepare();
        updateBufferTimeout();
    }

    void close() {
        closed = true;
        generation++;
        handler.removeCallbacks(introFinished);
        handler.removeCallbacks(episodeTimeout);
        handler.removeCallbacks(skipFailedEpisode);
        player.removeListener(this);
    }
}
