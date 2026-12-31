/*
 * NightDream
 * Copyright (C) 2025 Stefan Fruhner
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

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.util.Patterns;
import android.view.KeyEvent;
import android.webkit.URLUtil;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.IntentCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Metadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.extractor.metadata.icy.IcyInfo;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaStyleNotificationHelper;

import com.android.volley.VolleyError;
import com.android.volley.toolbox.ImageLoader;
import com.firebirdberlin.nightdream.Config;
import com.firebirdberlin.nightdream.HttpStatusCheckTask;
import com.firebirdberlin.nightdream.NightDreamActivity;
import com.firebirdberlin.nightdream.R;
import com.firebirdberlin.nightdream.Settings;
import com.firebirdberlin.nightdream.Utility;
import com.firebirdberlin.nightdream.VolumeControl;
import com.firebirdberlin.nightdream.events.AppEventBus;
import com.firebirdberlin.nightdream.events.OnAlarmStarted;
import com.firebirdberlin.nightdream.events.OnRadioConnectionChanged;
import com.firebirdberlin.nightdream.events.OnRadioStreamMetadataUpdated;
import com.firebirdberlin.nightdream.events.OnRadioStreamReadyForPlayback;
import com.firebirdberlin.nightdream.events.OnRadioStreamStarted;
import com.firebirdberlin.nightdream.events.OnRadioStreamStopped;
import com.firebirdberlin.nightdream.events.OnSleepTimeChanged;
import com.firebirdberlin.nightdream.models.SimpleTime;
import com.firebirdberlin.nightdream.repositories.VibrationHandler;
import com.firebirdberlin.nightdream.ui.VolleySingleton;
import com.firebirdberlin.radiostreamapi.PlaylistParser;
import com.firebirdberlin.radiostreamapi.PlaylistRequestTask;
import com.firebirdberlin.radiostreamapi.models.FavoriteRadioStations;
import com.firebirdberlin.radiostreamapi.models.PlaylistInfo;
import com.firebirdberlin.radiostreamapi.models.RadioStation;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

@OptIn(markerClass = UnstableApi.class)
public class RadioStreamService extends Service implements HttpStatusCheckTask.AsyncResponse,
        PlaylistRequestTask.AsyncResponse {

    private final java.util.function.Consumer<Object> eventListener = event -> {
        if (event instanceof OnSleepTimeChanged) {
            onEvent((OnSleepTimeChanged) event);
        }
    };

    protected static final int NOTIFY_ID = 1337;
    private static final String TAG = RadioStreamService.class.getSimpleName();
    private static final long ALARM_PLAYBACK_TIMEOUT_MILLIS = 30000L;
    private static final String ACTION_START = "start";
    private static final String ACTION_START_STREAM = "start stream";
    private static final String ACTION_STOP = "stop";
    public static final String ACTION_SWITCH_TO_RADIO_MODE = Config.ACTION_RADIO_STREAM_SWITCH_TO_RADIO_MODE;
    static public boolean isRunning = false;
    static public boolean alarmIsRunning = false;
    public static StreamingMode streamingMode = StreamingMode.INACTIVE;
    public static int currentStreamType = AudioManager.USE_DEFAULT_STREAM_TYPE;
    public static String EXTRA_RADIO_STATION_INDEX = "radioStationIndex";
    public static String EXTRA_TITLE = "title";
    static RadioStreamService mRadioStreamService = null;
    static private int radioStationIndex;
    static private RadioStation radioStation;
    private static int manualRadioStartRequestId;
    private static int connectingStationIndex = -1;
    private static int failedStationIndex = -1;
    private int manualRadioWifiRequestId = manualRadioStartRequestId;
    private static long sleepTimeInMillis = 0L;
    private static String streamURL = "";
    private static long muteDelayInMillis = 0;
    private static MediaSession mediaSession;
    final private Handler handler = new Handler(Looper.getMainLooper());
    private final IntentFilter myNoisyAudioStreamIntentFilter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
    long fadeInDelay = 50;
    int maxVolumePercent = 100;
    private ExoPlayer exoPlayer = null;
    private RadioPlaylistPlayback playlistPlayback;
    private boolean playlistFadeInStarted;
    private Settings settings = null;
    private SimpleTime alarmTime = null;
    private final ExecutorService alarmLoader = Executors.newSingleThreadExecutor();
    private RadioAlarmFallback localAlarm;
    private boolean stopping;
    private boolean foregroundFailed;
    private AudioManager alarmFocusManager;
    private final AudioManager.OnAudioFocusChangeListener alarmFocusListener = change -> {
        if (alarmFocusManager == null || exoPlayer == null || !alarmIsRunning) return;
        if (change == AudioManager.AUDIOFOCUS_GAIN) {
            exoPlayer.play();
        } else if (change == AudioManager.AUDIOFOCUS_LOSS) {
            startFallbackAlarm();
        } else {
            exoPlayer.pause();
            scheduleAlarmPlaybackTimeout();
        }
    };
    private boolean alarmPlaybackTimeoutPending;
    private boolean destroyed;
    private AlarmWifiService.WifiToken wifiToken;
    private AlarmWifiService.NetworkWait playbackNetworkWait;
    private final Runnable alarmPlaybackTimeout = () -> {
        alarmPlaybackTimeoutPending = false;
        if (alarmIsRunning && streamingMode == StreamingMode.ALARM
                && (exoPlayer == null || !exoPlayer.isPlaying())) {
            Log.w(TAG, "Radio alarm playback timed out; using local alarm");
            startFallbackAlarm();
        }
    };
    private static final long AD_VOLUME_TIMEOUT_MS = 5 * 60_000L;
    private static final Pattern ICY_AD_ID = Pattern.compile(
            "(?:^|;)\\s*AdCreativeId\\s*=\\s*'\\s*[^'\\s][^']*'\\s*(?:;|$)",
            Pattern.CASE_INSENSITIVE);
    private float currentVolume = 0.f;
    private boolean adTitle;
    private long adVolumeEndPosition = -1;
    private final Runnable adVolumeTimeout = this::scheduleAdVolumeTimeout;
    private final SharedPreferences.OnSharedPreferenceChangeListener adVolumePreferenceListener =
            (preferences, key) -> {
                if (Settings.RADIO_AD_VOLUME.equals(key)) {
                    applyPlayerVolume();
                }
            };
    private final VolumeControl.FadeInState fadeInState = new VolumeControl.FadeInState();
    private int currentStreamVolume = -1;
    private HttpStatusCheckTask statusCheckTask = null;
    private PlaylistRequestTask resolveStreamUrlTask = null;
    private final Runnable fadeOut = new Runnable() {
        @Override
        public void run() {
            handler.removeCallbacks(fadeOut);
            if (exoPlayer == null) return;
            if (RadioStreamService.streamingMode == StreamingMode.INACTIVE) {
                stop(getApplicationContext());
            }
            currentVolume -= 0.01f;
            if (currentVolume > 0.) {
                applyPlayerVolume();
                handler.postDelayed(fadeOut, 50);
            } else {
                stop(getApplicationContext());
            }
        }
    };
    private BecomingNoisyReceiver myNoisyAudioStreamReceiver;
    private VibrationHandler vibrator = null;
    private Intent intent;
    private final Runnable startSleep = new Runnable() {
        @Override
        public void run() {
            handler.removeCallbacks(startSleep);
            if (sleepTimeInMillis <= 0L || alarmIsRunning) {
                return;
            }
            sleepTimeInMillis = 0L;
            Settings settings = new Settings(getApplicationContext());
            settings.setSleepTimeInMillis(0L);
            handler.post(fadeOut);
        }
    };
    private MediaMetadata mediaMetaData = null;
    private Bitmap iconRadio;
    private ImageLoader.ImageContainer faviconRequest;

    public static void start(Context context, SimpleTime alarmTime) {
        Log.d(TAG, "start()");
        if (!Utility.hasNetworkConnection(context)) {
            Toast.makeText(context, R.string.message_no_data_connection, Toast.LENGTH_SHORT).show();
            AlarmService.startAlarm(context, alarmTime);
            return;
        }

        Intent i = new Intent(context, RadioStreamService.class);
        i.setAction(ACTION_START);
        if (alarmTime != null) {
            i.putExtras(alarmTime.toBundle());
        }
        Utility.startForegroundService(context, i);
    }

    public static int getCurrentRadioStationIndex() {
        if (streamingMode != StreamingMode.RADIO) {
            return -1;
        }

        return radioStationIndex;
    }

    public static void stopFadeInForVolumeControl(int stream) {
        RadioStreamService service = mRadioStreamService;
        if (!isRunning || stream != currentStreamType || service == null
                || service.exoPlayer == null || !service.fadeInState.shouldFadeIn()) {
            return;
        }

        AudioManager audio = (AudioManager) service.getSystemService(Context.AUDIO_SERVICE);
        if (audio == null) return;
        int volume = audio.getStreamVolume(stream);
        try {
            audio.setStreamVolume(stream,
                    VolumeControl.effectiveVolume(volume, service.exoPlayer.getVolume()), 0);
        } catch (SecurityException e) {
            Log.w(TAG, "System denied stream volume change", e);
            return;
        }
        service.handler.removeCallbacks(service.fadeIn);
        service.currentVolume = 1.f;
        service.applyPlayerVolume();
        service.fadeInState.cancel();
    }

    public static RadioStation getCurrentRadioStation() {
        if (streamingMode != StreamingMode.RADIO) {
            return null;
        }

        return radioStation;
    }

    public static int getConnectingStationIndex() {
        return connectingStationIndex;
    }

    public static int getFailedStationIndex() {
        return failedStationIndex;
    }

    private static void setConnectionState(int connectingIndex, int failedIndex) {
        if (connectingStationIndex == connectingIndex && failedStationIndex == failedIndex) return;
        connectingStationIndex = connectingIndex;
        failedStationIndex = failedIndex;
        AppEventBus.publish(new OnRadioConnectionChanged());
    }

    private void reportConnectionFailure() {
        if (streamingMode == StreamingMode.RADIO
                && manualRadioWifiRequestId == manualRadioStartRequestId) {
            setConnectionState(-1, radioStationIndex);
        }
    }

    public static void startStream(Context context, int radioStationIndex) {
        Log.d(TAG, "startStream()");
        if (!Utility.hasNetworkConnection(context)) {
            setConnectionState(-1, radioStationIndex);
            Toast.makeText(context, R.string.message_no_data_connection, Toast.LENGTH_SHORT).show();
            return;
        }

        Intent i = new Intent(context, RadioStreamService.class);
        i.setAction(ACTION_START_STREAM);
        i.putExtra(EXTRA_RADIO_STATION_INDEX, radioStationIndex);
        Log.i(TAG, "put extra " + radioStationIndex);
        Utility.startForegroundService(context, i);
    }

    public static void startManualRadioStream(Context context, int radioStationIndex) {
        Context appContext = context.getApplicationContext();
        int requestId = ++manualRadioStartRequestId;
        setConnectionState(radioStationIndex, -1);
        AlarmWifiService.runWhenManualRadioNetworkAvailable(
                appContext,
                () -> {
                    if (requestId == manualRadioStartRequestId) {
                        startStream(appContext, radioStationIndex);
                    }
                },
                () -> {
                    if (requestId == manualRadioStartRequestId) {
                        setConnectionState(-1, radioStationIndex);
                        AlarmWifiService.restoreAfterManualRadio(appContext);
                        Toast.makeText(appContext, R.string.message_no_data_connection,
                                Toast.LENGTH_LONG).show();
                    }
                }
        );
    }

    public static void stop(Context context) {
        if (mRadioStreamService != null) {
            mRadioStreamService.stopping = true;
            mRadioStreamService.stopLocalAlarm();
            mRadioStreamService.cancelAlarmPlaybackTimeout();
            mRadioStreamService.cancelPlaybackNetworkWait();
        }
        manualRadioStartRequestId++;
        setConnectionState(-1, -1);
        AlarmWifiService.restoreAfterManualRadio(context);
        Intent i = getStopIntent(context);
        context.stopService(i);
    }

    public static void switchToRadioMode(Context context) {
        if (mRadioStreamService != null && mRadioStreamService.localAlarm != null) {
            stop(context);
            return;
        }
        Intent i = new Intent(context, RadioStreamService.class);
        i.setAction(ACTION_SWITCH_TO_RADIO_MODE);
        Utility.startForegroundService(context, i);
    }

    private static Intent getStopIntent(Context context) {
        Intent i = new Intent(context, RadioStreamService.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return i;
    }

    public static boolean isSleepTimeSet() {
        long now = System.currentTimeMillis();
        return (sleepTimeInMillis > now);
    }

    private final Runnable fadeIn = new Runnable() {
        @Override
        public void run() {
            handler.removeCallbacks(fadeIn);
            if (exoPlayer == null) return;

            currentVolume += 0.01f;
            if (currentVolume <= maxVolumePercent / 100.) {
                //Log.i(TAG, "volume: " + currentVolume);
                applyPlayerVolume();
                handler.postDelayed(fadeIn, fadeInDelay);
            }
        }
    };

    @Override
    public void onCreate() {
        Log.d(TAG, "onCreate() called.");
        getSharedPreferences(Settings.PREFS_KEY, MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(adVolumePreferenceListener);
        vibrator = new VibrationHandler(this);

        startForeground();
        AppEventBus.addListener(eventListener);
    }

    private void startForeground() {
        NotificationCompat.Builder noteBuilder =
                Utility.buildNotification(this, Config.NOTIFICATION_CHANNEL_ID_RADIO)
                        .setContentTitle(getString(R.string.radio))
                        .setSmallIcon(R.drawable.ic_radio)
                        .setPriority(NotificationCompat.PRIORITY_MAX);

        Notification note = noteBuilder.build();

        note.flags |= Notification.FLAG_NO_CLEAR;
        note.flags |= Notification.FLAG_FOREGROUND_SERVICE;

        try {
            int foregroundServiceType = 0;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                foregroundServiceType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
            }
            ServiceCompat.startForeground(
                    this,
                    NOTIFY_ID,
                    note,
                    foregroundServiceType
            );
        } catch (RuntimeException e) {
            foregroundFailed = true;
            Log.e(TAG, "Failed to start foreground service", e);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private final Runnable timeout = new Runnable() {
        @Override
        public void run() {
            handler.removeCallbacks(timeout);
            handler.removeCallbacks(fadeIn);
            handler.removeCallbacks(fadeOut);
            handler.removeCallbacks(startSleep);
            handler.post(fadeOut);
        }
    };

    private void enableMediaSession() {
        Log.d(TAG, "enableMediaSession()");
        if (exoPlayer == null || mediaSession != null) return;

        mediaSession = new MediaSession.Builder(this, exoPlayer).build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf(startId);
            return Service.START_NOT_STICKY;
        }
        Log.d(TAG, "onStartCommand() called. Action: " + intent.getAction());
        settings = new Settings(this);
        isRunning = true;
        mRadioStreamService = this;

        handleMediaButtonIntent(intent);

        this.intent = intent;
        String action = intent.getAction();

        Bundle extras = intent.getExtras();
        if (action != null) {
            switch (action) {
                case ACTION_START:
                    if (extras != null) {
                        SimpleTime requested = new SimpleTime(extras);
                        if ((flags & START_FLAG_REDELIVERY) != 0 && !restoreAlarm(requested)) {
                            stopSelf(startId);
                            return START_NOT_STICKY;
                        }
                        wifiToken = AlarmWifiService.takeAlarmToken(this, wifiToken);
                        fadeInState.reset();
                        stopLocalAlarm();
                        stopping = false;
                        alarmIsRunning = true;
                        streamingMode = StreamingMode.ALARM;
                        alarmTime = requested;
                        if (foregroundFailed) {
                            // No foreground service exists to host a local player.
                            stopSelf();
                            return START_NOT_STICKY;
                        }
                        setAlarmVolume(settings.alarmVolume,
                                settings.radioStreamMusicIsAllowedForAlarms);

                        maxVolumePercent = Math.max(1, settings.getAlarmMaxVolumePercent());
                        fadeInDelay = settings.alarmFadeInDurationSeconds * 1000L / maxVolumePercent;

                        radioStationIndex = alarmTime.radioStationIndex;
                        if ((flags & START_FLAG_REDELIVERY) != 0) {
                            startFallbackAlarm();
                            handler.postDelayed(timeout, 60000 * 120);
                            NightDreamActivity.start(this);
                            return START_REDELIVER_INTENT;
                        }
                        startWhenNetworkAvailable(radioStationIndex);
                        // stop the alarm automatically after playing for two hours
                        handler.postDelayed(timeout, 60000 * 120);
                        NightDreamActivity.start(this);
                    }
                    break;
                case ACTION_START_STREAM:
                    if (extras != null) {
                        wifiToken = AlarmWifiService.takeManualRadioToken(this, wifiToken);
                        manualRadioWifiRequestId = manualRadioStartRequestId;
                        stopLocalAlarm();
                        stopping = false;
                        cancelAlarmPlaybackTimeout();
                        alarmIsRunning = false;
                        fadeInState.reset();
                        alarmTime = new SimpleTime(extras);
                        radioStationIndex = intent.getIntExtra(EXTRA_RADIO_STATION_INDEX, -1);

                        streamingMode = StreamingMode.RADIO;
                        if (foregroundFailed) {
                            reportConnectionFailure();
                            Toast.makeText(this, R.string.radio_stream_failure,
                                    Toast.LENGTH_SHORT).show();
                            stopSelf();
                            return START_NOT_STICKY;
                        }
                        AppEventBus.publish(new OnRadioStreamStarted(radioStationIndex));
                        currentStreamType = AudioManager.STREAM_MUSIC;
                        fadeInDelay = 50;
                        if (myNoisyAudioStreamReceiver == null) {
                            myNoisyAudioStreamReceiver = new BecomingNoisyReceiver();
                            ContextCompat.registerReceiver(this, myNoisyAudioStreamReceiver, myNoisyAudioStreamIntentFilter, ContextCompat.RECEIVER_NOT_EXPORTED);
                        }

                        startWhenNetworkAvailable(radioStationIndex);
                    }
                    break;
                case ACTION_STOP:
                    Log.d(TAG, "stopself");
                    stopping = true;
                    stopSelf();
                    break;
                case ACTION_SWITCH_TO_RADIO_MODE:
                    if (streamingMode == StreamingMode.ALARM) {
                        if (localAlarm != null) {
                            stop(this);
                            return START_NOT_STICKY;
                        }
                        wifiToken = AlarmWifiService.takeManualRadioToken(this, wifiToken);
                        streamingMode = StreamingMode.RADIO;
                        alarmIsRunning = false;
                        cancelAlarmPlaybackTimeout();
                        restoreAlarmVolume();
                        currentStreamVolume = -1;
                        currentStreamType = AudioManager.STREAM_MUSIC;
                        releaseAlarmFocus();
                        if (exoPlayer != null) {
                            exoPlayer.setAudioAttributes(playbackAttributes(false), true);
                        }
                        handler.removeCallbacks(timeout);
                        updateNotification(getResources().getString(R.string.radio_playing));

                        AppEventBus.publish(new OnRadioStreamStarted(radioStationIndex));
                    }
                    break;
            }
        }

        if (!alarmIsRunning) {
            // re-init the sleep timer
            sleepTimeInMillis = settings.sleepTimeInMillis;
            initSleepTime();
        } else {
            sleepTimeInMillis = 0L;
        }

        return Service.START_REDELIVER_INTENT;
    }

    private boolean restoreAlarm(SimpleTime requested) {
        if (requested.autoStopAtMillis == 0) return true;
        if (requested.autoStopAtMillis <= System.currentTimeMillis()) return false;
        // Snooze and auto-stop look up this process-local event after a restart.
        if (AlarmHandlerService.getCurrentlyActiveAlarm() == null) {
            AppEventBus.postSticky(new OnAlarmStarted(requested));
        }
        return true;
    }

    private void initSleepTime() {
        handler.removeCallbacks(startSleep);
        long now = System.currentTimeMillis();
        if (sleepTimeInMillis > now) {
            handler.postDelayed(startSleep, sleepTimeInMillis - now);
        }
    }

    private void loadRadioFavIcon() {
        String faviconUrl = radioStation.favIcon;
        if (!URLUtil.isValidUrl(faviconUrl) || !Patterns.WEB_URL.matcher(faviconUrl).matches()) {
            return;
        }

        ImageLoader imageLoader = VolleySingleton.getInstance(this).getImageLoader();
        faviconRequest = imageLoader.get(faviconUrl, new ImageLoader.ImageListener() {
            @Override
            public void onResponse(ImageLoader.ImageContainer imageContainer, boolean isImmediate) {
                Bitmap bitmap = imageContainer.getBitmap();
                if (bitmap != null) {
                    iconRadio = bitmap;
                }
            }

            @Override
            public void onErrorResponse(VolleyError error) {
                Log.e(TAG, "Failed to load radio favicon", error);
            }
        });
    }

    private void cancelFaviconRequest() {
        if (faviconRequest != null) {
            faviconRequest.cancelRequest();
            faviconRequest = null;
        }
    }

    private void checkStreamAndStart(int radioStationIndex) {
        cancelFaviconRequest();
        Log.i(TAG, "checkStreamAndStart radioStationIndex=" + radioStationIndex);

        if (playlistPlayback != null) {
            playlistPlayback.close();
            playlistPlayback = null;
        }
        cancelStreamRequests();

        cancelAlarmPlaybackTimeout();
        scheduleAlarmPlaybackTimeout();
        streamURL = "";
        iconRadio = BitmapFactory.decodeResource(getResources(), R.drawable.ic_radio);

        if (radioStationIndex > -1) {
            FavoriteRadioStations stations = settings.getFavoriteRadioStations();
            if (stations != null) {
                radioStation = stations.get(radioStationIndex);
                if (radioStation != null) {
                    streamURL = radioStation.stream;
                    muteDelayInMillis = radioStation.muteDelayInMillis;
                    loadRadioFavIcon();
                }
            }
        }
        if (PlaylistParser.isPlaylistUrl(streamURL)) {
            resolveStreamUrlTask = new PlaylistRequestTask(this);
            resolveStreamUrlTask.execute(streamURL);
        } else {
            statusCheckTask = new HttpStatusCheckTask(this);
            statusCheckTask.execute(streamURL);
        }
    }

    private void cancelStreamRequests() {
        if (statusCheckTask != null) {
            statusCheckTask.cancel(true);
            statusCheckTask = null;
        }
        if (resolveStreamUrlTask != null) {
            resolveStreamUrlTask.cancel(true);
            resolveStreamUrlTask = null;
        }
    }

    private void startWhenNetworkAvailable(int stationIndex) {
        cancelPlaybackNetworkWait();
        if (!settings.radioStreamActivateWiFi || Utility.hasNetworkConnection(this)) {
            checkStreamAndStart(stationIndex);
            return;
        }
        playbackNetworkWait = new AlarmWifiService.NetworkWait(this, () -> {
            playbackNetworkWait = null;
            if (!destroyed) {
                checkStreamAndStart(stationIndex);
            }
        }, () -> {
            playbackNetworkWait = null;
            if (destroyed) return;
            if (alarmIsRunning) {
                startFallbackAlarm();
            } else {
                reportConnectionFailure();
                stopSelf();
            }
        });
        playbackNetworkWait.run();
    }

    private void cancelPlaybackNetworkWait() {
        if (playbackNetworkWait != null) {
            playbackNetworkWait.cancel();
            playbackNetworkWait = null;
        }
    }

    @Override
    public void onPlaylistRequestFinished(PlaylistInfo result) {
        if (ignoreRadioCallbacks()) return;
        if (result != null && result.valid) {
            statusCheckTask = new HttpStatusCheckTask(this);
            statusCheckTask.execute(result.streamUrl);
            return;
        }

        if (alarmIsRunning) {
            startFallbackAlarm();
            return;
        }

        reportConnectionFailure();
        Toast.makeText(this, getString(R.string.radio_stream_failure), Toast.LENGTH_SHORT).show();
        stopSelf();
    }

    @Override
    public void onStatusCheckFinished(HttpStatusCheckTask.HttpStatusCheckResult checkResult) {
        if (ignoreRadioCallbacks()) return;
        if (checkResult != null && checkResult.isSuccess()) {
            streamURL = checkResult.url;
            playStream();
            return;
        }

        if (alarmIsRunning) {
            startFallbackAlarm();
            return;
        }

        reportConnectionFailure();
        Toast.makeText(this, getString(R.string.radio_stream_failure), Toast.LENGTH_SHORT).show();
        stopSelf();
    }

    @Override
    public void onDestroy() {
        cancelFaviconRequest();
        Log.d(TAG, "onDestroy() called.");
        getSharedPreferences(Settings.PREFS_KEY, MODE_PRIVATE)
                .unregisterOnSharedPreferenceChangeListener(adVolumePreferenceListener);
        destroyed = true;
        boolean startLocalAlarm = foregroundFailed && alarmIsRunning && !stopping;
        stopLocalAlarm();
        alarmLoader.shutdown();
        cancelAlarmPlaybackTimeout();
        boolean wasAlarm = streamingMode == StreamingMode.ALARM;
        boolean wasManualRadio = streamingMode == StreamingMode.RADIO;
        cancelPlaybackNetworkWait();
        AppEventBus.removeListener(eventListener);
        sleepTimeInMillis = 0L;

        cancelStreamRequests();

        if (streamingMode == StreamingMode.ALARM) {
            restoreAlarmVolume();
        }

        handler.removeCallbacks(fadeIn);
        handler.removeCallbacks(fadeOut);
        handler.removeCallbacks(timeout);
        handler.removeCallbacks(startSleep);
        stopPlaying();
        if (myNoisyAudioStreamReceiver != null) {
            unregisterReceiver(myNoisyAudioStreamReceiver);
        }

        isRunning = false;
        mRadioStreamService = null;
        alarmIsRunning = false;
        radioStationIndex = -1;
        radioStation = null;
        streamingMode = StreamingMode.INACTIVE;

        if (startLocalAlarm) {
            AlarmWifiService.prepareForAlarm(this);
        }
        AlarmWifiService.releaseWifiToken(this, wifiToken);
        boolean hadToken = wifiToken != null;
        wifiToken = null;
        // Legacy callers may have prepared WiFi without delivering a start command yet.
        if (wasManualRadio && manualRadioWifiRequestId == manualRadioStartRequestId) {
            setConnectionState(-1, failedStationIndex);
            if (!hadToken) {
                AlarmWifiService.restoreAfterManualRadio(this);
            }
        }
        if (wasAlarm && !hadToken && !startLocalAlarm) {
            AlarmWifiService.restoreAfterAlarm(this);
        }
        AppEventBus.publish(new OnRadioStreamStopped());
        stopForeground(Service.STOP_FOREGROUND_REMOVE);
        if (startLocalAlarm) {
            AlarmService.startAlarm(this, alarmTime);
        }
    }

    public void setAlarmVolume(int volume, boolean useMusicStream) {
        AudioManager audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (audioManager == null) {
            return;
        }
        currentStreamType =
                (useMusicStream) ? AudioManager.STREAM_MUSIC : AudioManager.STREAM_ALARM;

        int maxVolume = audioManager.getStreamMaxVolume(currentStreamType);
        volume = (int) (volume / 7. * maxVolume);

        Log.i(TAG, "max volume: " + maxVolume);
        Log.i(TAG, "volume: " + volume);
        currentStreamVolume = audioManager.getStreamVolume(currentStreamType);
        try {
            audioManager.setStreamVolume(currentStreamType, volume, 0);
        } catch (SecurityException e) {
            Log.w(TAG, "System denied stream volume change", e);
        }
    }

    private void restoreAlarmVolume() {
        if (currentStreamVolume < 0) return;
        AudioManager audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (audioManager == null) {
            return;
        }
        try {
            audioManager.setStreamVolume(currentStreamType, currentStreamVolume, 0);
        } catch (SecurityException e) {
            Log.w(TAG, "System denied stream volume change", e);
        }
    }

    private boolean ignoreRadioCallbacks() {
        return destroyed || stopping || localAlarm != null;
    }

    void startFallbackAlarm() {
        if (ignoreRadioCallbacks() || !alarmIsRunning) return;
        localAlarm = new RadioAlarmFallback(this, settings, alarmLoader);
        cancelAlarmPlaybackTimeout();
        cancelPlaybackNetworkWait();
        cancelStreamRequests();
        cancelFaviconRequest();
        stopPlaying();
        restoreAlarmVolume();
        currentStreamVolume = -1;
        setAlarmVolume(settings.alarmVolume, false);
        requestAlarmFocus();
        localAlarm.start(alarmTime);
        if (alarmTime != null && alarmTime.vibrate) {
            vibrator.startVibration();
        }
        Notification note = Utility.buildNotification(this, Config.NOTIFICATION_CHANNEL_ID_RADIO)
                .setContentTitle(getString(R.string.alarm))
                .setSmallIcon(R.drawable.ic_audio)
                .setOngoing(true)
                .build();
        notifyPlayback(note);
    }

    private void stopLocalAlarm() {
        if (localAlarm == null) return;
        localAlarm.close();
        localAlarm = null;
        vibrator.stopVibration();
        releaseAlarmFocus();
        restoreAlarmVolume();
        currentStreamVolume = -1;
    }

    private void scheduleAlarmPlaybackTimeout() {
        if (ignoreRadioCallbacks() || !alarmIsRunning
                || streamingMode != StreamingMode.ALARM || alarmPlaybackTimeoutPending) return;
        alarmPlaybackTimeoutPending = true;
        handler.postDelayed(alarmPlaybackTimeout, ALARM_PLAYBACK_TIMEOUT_MILLIS);
    }

    private void cancelAlarmPlaybackTimeout() {
        handler.removeCallbacks(alarmPlaybackTimeout);
        alarmPlaybackTimeoutPending = false;
    }

    private void handlePlaybackActivity(boolean isPlaying) {
        if (isPlaying) {
            cancelAlarmPlaybackTimeout();
        } else {
            scheduleAlarmPlaybackTimeout();
        }
    }

    private static AudioAttributes playbackAttributes(boolean alarm) {
        return new AudioAttributes.Builder()
                .setUsage(alarm ? C.USAGE_ALARM : C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build();
    }

    // Media3 only manages focus for media and game usage.
    @SuppressWarnings("deprecation")
    private boolean requestAlarmFocus() {
        AudioManager manager = getSystemService(AudioManager.class);
        if (manager == null) return false;
        int result = manager.requestAudioFocus(alarmFocusListener, AudioManager.STREAM_ALARM,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false;
        alarmFocusManager = manager;
        return true;
    }

    @SuppressWarnings("deprecation")
    private void releaseAlarmFocus() {
        if (alarmFocusManager != null) {
            alarmFocusManager.abandonAudioFocus(alarmFocusListener);
            alarmFocusManager = null;
        }
    }

    private void applyPlayerVolume() {
        if (exoPlayer == null) return;
        float multiplier = 1.f;
        if (adVolumeEndPosition >= 0) {
            int percent = getSharedPreferences(Settings.PREFS_KEY, MODE_PRIVATE)
                    .getInt(Settings.RADIO_AD_VOLUME, 100);
            multiplier = Math.max(0, Math.min(100, percent)) / 100.f;
        }
        exoPlayer.setVolume(currentVolume * multiplier);
    }

    private void resetAdVolume() {
        adTitle = false;
        adVolumeEndPosition = -1;
        handler.removeCallbacks(adVolumeTimeout);
        applyPlayerVolume();
    }

    private void scheduleAdVolumeTimeout() {
        handler.removeCallbacks(adVolumeTimeout);
        if (adVolumeEndPosition < 0 || exoPlayer == null || !exoPlayer.isPlaying()) return;

        long remaining = adVolumeEndPosition - exoPlayer.getCurrentPosition();
        if (remaining > 0) {
            handler.postDelayed(adVolumeTimeout, remaining);
        } else {
            adVolumeEndPosition = -1;
            applyPlayerVolume();
        }
    }

    static boolean isIcyAdvertisement(@Nullable String title, @NonNull byte[] metadata) {
        return (title != null && "Werbung".equalsIgnoreCase(title.trim()))
                || ICY_AD_ID.matcher(new String(metadata, StandardCharsets.UTF_8)).find();
    }

    private void updateAdVolume(@NonNull IcyInfo info) {
        boolean advertisement = isIcyAdvertisement(info.title, info.rawMetadata);
        if (!advertisement && Utility.isEmpty(info.title)) return;
        if (!advertisement) {
            if (adTitle) {
                resetAdVolume();
            }
        } else if (!adTitle && exoPlayer != null) {
            adTitle = true;
            adVolumeEndPosition = exoPlayer.getCurrentPosition() + AD_VOLUME_TIMEOUT_MS;
            applyPlayerVolume();
            scheduleAdVolumeTimeout();
        }
    }

    private void playStream() {
        Log.i(TAG, "playStream() " + streamURL);

        boolean isPlaylist = radioStation != null && radioStation.playlistIntroMinutes >= 0;
        // These timers were scheduled before the asynchronous stream check completed.
        stopPlaying(isPlaylist);

        playlistFadeInStarted = false;

        if (exoPlayer == null) {
            Log.d(TAG, "init exoPlayer");

            boolean alarm = currentStreamType == AudioManager.STREAM_ALARM;
            if (alarm && !requestAlarmFocus()) {
                startFallbackAlarm();
                return;
            }
            exoPlayer = new ExoPlayer.Builder(getApplicationContext())
                    .setAudioAttributes(playbackAttributes(alarm), !alarm)
                    .build();

            exoPlayer.setMediaItem(MediaItem.fromUri(streamURL));
            exoPlayer.prepare();

            exoPlayer.addListener(new Player.Listener() {
                @Override
                public void onPlaybackStateChanged(@Player.State int state) {
                    Log.d(TAG, "onPlaybackStateChanged() state: " + state);
                    handleStateChange(state);
                }

                @Override
                public void onIsPlayingChanged(boolean isPlaying) {
                    if (ignoreRadioCallbacks()) return;
                    Log.d(TAG, "onIsPlayingChanged() isPlaying: " + isPlaying);
                    handlePlaybackActivity(isPlaying);
                    scheduleAdVolumeTimeout();

                    if (isPlaying) {
                        Log.d(TAG, "onIsPlayingChanged: Play");

                        if (mediaMetaData != null && mediaMetaData.title != null) {
                            updateNotification(mediaMetaData.title.toString());
                        } else {
                            updateNotification(getResources().getString(R.string.radio_playing));
                        }

                    } else if (!exoPlayer.getPlayWhenReady()) {
                        Log.d(TAG, "onIsPlayingChanged: PAUSED");
                        handler.removeCallbacks(fadeIn);
                        updateNotification(getResources().getString(R.string.radio_paused));
                    }
                }

                @Override
                public void onPlayerError(@NonNull PlaybackException error) {
                    if (ignoreRadioCallbacks()) return;
                    Log.e(TAG, "Exoplayer Error: " + error.getMessage());
                    if (playlistPlayback != null && playlistPlayback.handleError()) return;
                    reportConnectionFailure();
                    updateNotification(error.getMessage());
                    if (alarmIsRunning) {
                        startFallbackAlarm();
                    } else {
                        stopSelf();
                    }
                }

                @Override
                public void onMediaItemTransition(@Nullable MediaItem item, int reason) {
                    resetAdVolume();
                }

                @Override
                public void onMetadata(@NonNull Metadata metadata) {
                    if (exoPlayer == null) return;
                    MediaItem item = exoPlayer.getCurrentMediaItem();
                    if (item == null || item.localConfiguration == null
                            || !streamURL.equals(item.localConfiguration.uri.toString())) return;

                    for (int i = 0; i < metadata.length(); i++) {
                        if (metadata.get(i) instanceof IcyInfo) {
                            updateAdVolume((IcyInfo) metadata.get(i));
                        }
                    }
                }

                @Override
                public void onMediaMetadataChanged(@NonNull MediaMetadata metadata) {
                    Log.i(TAG, "onMediaMetadataChanged:" + metadata.title);
                    mediaMetaData = metadata;
                    if (metadata.title != null) {
                        updateNotification(metadata.title.toString());
                        AppEventBus.publish(new OnRadioStreamMetadataUpdated(radioStationIndex, metadata.title.toString()));
                    }
                }
            });

            Log.d(TAG, "exoPlayer.play()");
            currentVolume = 0.f;
            applyPlayerVolume();
            exoPlayer.setPlayWhenReady(true);
            enableMediaSession();
            exoPlayer.play();
            if (isPlaylist && !RadioPlaylistSnooze.isLiveOnly(this, alarmTime)) {
                playlistPlayback = new RadioPlaylistPlayback(this, exoPlayer, handler,
                        radioStation.playlistIntroMinutes,
                        streamURL, radioStation.name);
                playlistPlayback.start();
            }
        }
    }

    private void handleStateChange(int state) {

        if (ignoreRadioCallbacks()) return;
        Log.d(TAG, "state:" + state);
        switch (state) {
            case ExoPlayer.STATE_READY:
                Log.d(TAG, "The player is able to immediately play from its current position.");

                if (streamingMode == StreamingMode.RADIO
                        && manualRadioWifiRequestId == manualRadioStartRequestId) {
                    setConnectionState(-1, -1);
                }
                AppEventBus.publish(new OnRadioStreamReadyForPlayback(radioStationIndex));
                boolean initialPlaylistPlayback = playlistPlayback == null
                        || !playlistFadeInStarted;
                if (fadeInState.shouldFadeIn() && initialPlaylistPlayback) {
                    currentVolume = 0.f;
                    handler.postDelayed(fadeIn, muteDelayInMillis);
                }
                playlistFadeInStarted = true;
                if (initialPlaylistPlayback) {
                    updateNotification(getResources().getString(R.string.radio_muting));
                }

                if (currentStreamType == AudioManager.STREAM_ALARM && alarmTime != null
                        && alarmTime.vibrate && vibrator != null) {
                    vibrator.startVibration();
                }

                break;
            case ExoPlayer.STATE_ENDED:
                Log.d(TAG, "The player finished playing all media");
                if (playlistPlayback == null) {
                    handler.removeCallbacks(fadeIn);
                }
                if (playlistPlayback == null || playlistPlayback.isPlayingLiveRadio()) {
                    reportConnectionFailure();
                    startFallbackAlarm();
                }
                break;
            case Player.STATE_BUFFERING:
                scheduleAlarmPlaybackTimeout();
                if (streamingMode == StreamingMode.RADIO
                        && manualRadioWifiRequestId == manualRadioStartRequestId) {
                    setConnectionState(radioStationIndex, -1);
                }
                updateNotification(getResources().getString(R.string.radio_connecting));
                break;
            case Player.STATE_IDLE:
                break;
        }

    }

    public void stopPlaying() {
        stopPlaying(false);
    }

    private void stopPlaying(boolean preserveTimers) {
        Log.d(TAG, "stopPlaying()");
        handler.removeCallbacks(adVolumeTimeout);
        releaseAlarmFocus();

        if (playlistPlayback != null) {
            playlistPlayback.close();
            playlistPlayback = null;
        }

        if (!preserveTimers) {
            handler.removeCallbacks(timeout);
            handler.removeCallbacks(startSleep);
        }
        handler.removeCallbacks(fadeIn);
        handler.removeCallbacks(fadeOut);

        if (exoPlayer != null) {
            if (exoPlayer.isPlaying()) {
                Log.i(TAG, "exoPlayer.stop()");
                exoPlayer.stop();
            }
            exoPlayer.release();
            exoPlayer = null;
        }
        resetAdVolume();

        if (vibrator != null) {
            vibrator.stopVibration();
        }

        if (mediaSession != null) {
            mediaSession.release();
            mediaSession = null;
        }
    }

    @UnstableApi
    private void updateNotification(String title) {
        if (ignoreRadioCallbacks()) return;
        Log.i(TAG, "UpdateNotification() Title: " + title);

        NotificationManagerCompat notificationManager = NotificationManagerCompat.from(this);

        Intent notificationIntent = new Intent(this, NightDreamActivity.class);
        PendingIntent contentIntent = Utility.getImmutableActivity(this, 0, notificationIntent);

        if (mediaSession == null) {
            enableMediaSession();
        }

        NotificationChannel channelRadio = notificationManager.getNotificationChannel(Config.NOTIFICATION_CHANNEL_ID_RADIO);
        if (channelRadio == null) {
            Utility.createNotificationChannels(this);
        }

        NotificationCompat.Builder noteBuilder = Utility.buildNotification(this, Config.NOTIFICATION_CHANNEL_ID_RADIO)
                .setContentIntent(contentIntent)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setSmallIcon(R.drawable.ic_radio)
                .setLargeIcon(iconRadio)
                .setTicker(title)
                .setContentText(title)
                .setWhen(System.currentTimeMillis())
                .setUsesChronometer(true);

        if (mediaSession != null) {
            noteBuilder.setStyle(
                    new MediaStyleNotificationHelper.MediaStyle(mediaSession)
                            .setShowActionsInCompactView(1, 2, 3)
            );
        }

        if (radioStation != null) {
            noteBuilder.setContentTitle(radioStation.name);
        } else {
            noteBuilder.setContentTitle(currentRadioStationName(intent));
        }

        addActionButtonsToNotificationBuilder(noteBuilder);

        Notification note = noteBuilder.build();

        note.flags |= Notification.FLAG_NO_CLEAR;
        note.flags |= Notification.FLAG_FOREGROUND_SERVICE;

        notifyPlayback(note);
    }

    @SuppressLint("MissingPermission")
    private void notifyPlayback(Notification note) {
        // Updating an existing notice must not require another foreground promotion.
        try {
            NotificationManagerCompat.from(this).notify(NOTIFY_ID, note);
        } catch (SecurityException e) {
            Log.w(TAG, "Playback notification update denied", e);
        }
    }

    /*
     * add stop button for normal radio, and for alarm radio preview (stream started in
     * preferences dialog), but not for alarm
     */
    private void addActionButtonsToNotificationBuilder(NotificationCompat.Builder noteBuilder) {
        Log.d(TAG, "addActionButton");

        noteBuilder.addAction(notificationStopAction());
        noteBuilder.addAction(notificationPreviousStationAction());
        noteBuilder.addAction(notificationPlayPauseAction());
        noteBuilder.addAction(notificationNextStationAction());
    }

    private NotificationCompat.Action notificationStopAction() {
        Intent intent = new Intent(this, RadioStreamService.class);
        intent.setAction(RadioStreamService.ACTION_STOP);

        PendingIntent pi = Utility.getImmutableService(
                this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT
        );

        return new NotificationCompat.Action.Builder(
                R.drawable.ic_radio,
                getString(R.string.action_stop),
                pi
        ).build();
    }

    private NotificationCompat.Action notificationPlayPauseAction() {
        Log.d(TAG, "notificationPlayPauseAction()");

        if (exoPlayer != null && exoPlayer.isPlaying()) {
            return new NotificationCompat.Action(
                    R.drawable.media3_icon_pause, getString(R.string.radio_pause),
                    buildMediaButtonPendingIntent(this, Player.COMMAND_PLAY_PAUSE)
            );
        } else {
            return new NotificationCompat.Action(
                    R.drawable.media3_icon_play, getString(R.string.radio_play),
                    buildMediaButtonPendingIntent(this, Player.COMMAND_PLAY_PAUSE)
            );
        }
    }

    private NotificationCompat.Action notificationNextStationAction() {
        return new NotificationCompat.Action(
                R.drawable.media3_icon_next, getString(R.string.radio_next),
                buildMediaButtonPendingIntent(this, Player.COMMAND_SEEK_TO_NEXT)
        );
    }

    private NotificationCompat.Action notificationPreviousStationAction() {
        return new NotificationCompat.Action(
                R.drawable.media3_icon_previous, getString(R.string.radio_previous),
                buildMediaButtonPendingIntent(this, Player.COMMAND_SEEK_TO_PREVIOUS)
        );
    }

    private String currentRadioStationName(Intent intent) {
        if (intent != null) {
            int currentIndex = intent.getIntExtra(EXTRA_RADIO_STATION_INDEX, -1);
            RadioStation station = settings.getFavoriteRadioStation(currentIndex);
            if (station != null && station.name != null && !station.name.isEmpty()) {
                return station.name;
            }
        }
        return "";
    }

    private void skipToNextStation() {
        Log.d(TAG, "skipToNextStation() called.");

        if (streamingMode != StreamingMode.RADIO) {
            return;
        }

        int currentIndex = getCurrentRadioStationIndex();
        if (currentIndex < 0) {
            return;
        }

        FavoriteRadioStations stations = settings.getFavoriteRadioStations();
        int nextStationIndex = stations.nextAvailableIndex(currentIndex);
        Log.d(TAG, "nextStationIndex: " + nextStationIndex);

        if (nextStationIndex > -1) {
            mediaMetaData = null;
            startStream(this, nextStationIndex);
        }
    }

    private void skipToPreviousStation() {
        Log.d(TAG, "skipToPreviousStation() called.");

        if (streamingMode != StreamingMode.RADIO) {
            return;
        }

        int currentIndex = getCurrentRadioStationIndex();
        if (currentIndex < 0) {
            return;
        }

        FavoriteRadioStations stations = settings.getFavoriteRadioStations();
        int previousStationIndex = stations.previousAvailableIndex(currentIndex);
        Log.d(TAG, "previousStationIndex: " + previousStationIndex);

        if (previousStationIndex > -1) {
            mediaMetaData = null;
            startStream(this, previousStationIndex);
        }
    }

    public void onEvent(OnSleepTimeChanged event) {
        sleepTimeInMillis = event.sleepTimeInMillis;
        initSleepTime();
    }

    public enum StreamingMode {INACTIVE, ALARM, RADIO}

    public static class MediaReceiver extends BroadcastReceiver {

        public MediaReceiver() {
        }

        @Override
        public void onReceive(Context context, Intent intent) {
            Log.d(TAG, "MediaReceiver");
            if (mRadioStreamService != null) {
                mRadioStreamService.handleMediaButtonIntent(intent);
            } else if (intent != null && Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())) {
                Intent serviceIntent = new Intent(intent);
                serviceIntent.setClass(context, RadioStreamService.class);
                Utility.startForegroundService(context, serviceIntent);
            }
        }
    }

    private class BecomingNoisyReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            Log.d(TAG, "BecomingNoisyReceiver");
            handleMediaButtonIntent(intent);
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                Log.d(TAG, "stopself");
                stopSelf();
            }
        }
    }

    private void handleMediaButtonIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())) {
            return;
        }
        KeyEvent ke = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent.class);
        if (ke == null || ke.getAction() != KeyEvent.ACTION_DOWN) {
            return;
        }
        switch (ke.getKeyCode()) {
            case KeyEvent.KEYCODE_MEDIA_PLAY:
                if (exoPlayer != null) {
                    exoPlayer.setPlayWhenReady(true);
                }
                break;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                if (exoPlayer != null) {
                    exoPlayer.setPlayWhenReady(false);
                }
                break;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_HEADSETHOOK:
                if (exoPlayer != null) {
                    exoPlayer.setPlayWhenReady(!exoPlayer.getPlayWhenReady());
                }
                break;
            case KeyEvent.KEYCODE_MEDIA_NEXT:
                skipToNextStation();
                break;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                skipToPreviousStation();
                break;
            case KeyEvent.KEYCODE_MEDIA_STOP:
                stopSelf();
                break;
        }
    }

    private static PendingIntent buildMediaButtonPendingIntent(Context context, int playerCommand) {
        int keyCode;
        if (playerCommand == Player.COMMAND_PLAY_PAUSE) {
            keyCode = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
        } else if (playerCommand == Player.COMMAND_SEEK_TO_NEXT) {
            keyCode = KeyEvent.KEYCODE_MEDIA_NEXT;
        } else if (playerCommand == Player.COMMAND_SEEK_TO_PREVIOUS) {
            keyCode = KeyEvent.KEYCODE_MEDIA_PREVIOUS;
        } else if (playerCommand == Player.COMMAND_STOP) {
            keyCode = KeyEvent.KEYCODE_MEDIA_STOP;
        } else {
            return null;
        }

        Intent intent = new Intent(Intent.ACTION_MEDIA_BUTTON);
        intent.setClass(context, MediaReceiver.class);
        intent.putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
        return Utility.getImmutableBroadcast(context, keyCode, intent);
    }
}
