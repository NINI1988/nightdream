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

package com.firebirdberlin.nightdream.ui;

import android.content.Context;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.LightingColorFilter;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.RelativeLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.FragmentManager;

import com.firebirdberlin.nightdream.R;
import com.firebirdberlin.nightdream.Settings;
import com.firebirdberlin.nightdream.Utility;
import com.firebirdberlin.nightdream.events.AppEventBus;
import com.firebirdberlin.nightdream.events.OnRadioConnectionChanged;
import com.firebirdberlin.nightdream.events.OnRadioStreamMetadataUpdated;
import com.firebirdberlin.nightdream.events.OnRadioStreamReadyForPlayback;
import com.firebirdberlin.nightdream.events.OnRadioStreamStarted;
import com.firebirdberlin.nightdream.events.OnRadioStreamStopped;
import com.firebirdberlin.nightdream.services.RadioStreamService;
import com.firebirdberlin.radiostreamapi.models.FavoriteRadioStations;
import com.firebirdberlin.radiostreamapi.models.RadioStation;

public class WebRadioLayout extends RelativeLayout {

    public static String TAG = WebRadioLayout.class.getSimpleName();
    final private Handler handler = new Handler(Looper.getMainLooper());
    private final Context context;
    public boolean locked = false;
    FavoriteRadioStations stations;
    private TextView textView;
    private ImageView buttonSleepTimer;
    private ImageView volumeMutedIndicator;
    private boolean showConnectingHint = false;
    private ProgressBar spinner;
    private Settings settings;
    private String metaTitle = null;
    private final java.util.function.Consumer<Object> eventListener = event -> {
        if (event instanceof OnRadioConnectionChanged) {
            metaTitle = null;
            handler.removeCallbacks(this.resetDefaultText);
            setShowConnectingHint(RadioStreamService.getConnectingStationIndex() >= 0);
            updateText();
        } else if (event instanceof OnRadioStreamStarted) {
            setShowConnectingHint(true);
            updateText();
        } else if (event instanceof OnRadioStreamReadyForPlayback) {
            setShowConnectingHint(false);
            updateText();
        } else if (event instanceof OnRadioStreamMetadataUpdated) {
            if (RadioStreamService.getConnectingStationIndex() >= 0
                    || RadioStreamService.getFailedStationIndex() >= 0) return;
            setShowConnectingHint(false);
            metaTitle = ((OnRadioStreamMetadataUpdated) event).title;
            showMetaTitle(metaTitle);
        } else if (event instanceof OnRadioStreamStopped) {
            Log.d(TAG, "AppEventBus - OnRadioStreamStopped");
            if (RadioStreamService.getConnectingStationIndex() >= 0) {
                updateText();
                return;
            }
            metaTitle = null;
            updateText();
            setShowConnectingHint(false);
            activeStationIndex = null;
            updateButtonState();
        }
    };
    private AudioVolumeContentObserver audioVolumeContentObserver = null;
    private UserInteractionObserver userInteractionObserver;
    private int currentVolume = -1;
    private int accentColor = -1;
    private int textColor = -1;
    private int maxNumButtons = 0;
    private Integer activeStationIndex;
    private final OnClickListener buttonOnClickListener = new OnClickListener() {
        @Override
        public void onClick(final View v) {
            int index = Integer.parseInt((String) v.getTag());
            Log.d(TAG, "buttonOnClickListener: " + index);

            if (activeStationIndex != null && index == activeStationIndex) {
                stopRadioStream();
                activeStationIndex = null;
                updateButtonState();
            } else {
                Settings.setLastActiveRadioStation(context, index);
                startRadioStreamOrShowDialog(index);
            }
        }
    };
    private final OnLongClickListener buttonOnLongClickListener = v -> {
        int stationIndex = Integer.parseInt((String) v.getTag());
        showRadioStreamDialog(stationIndex);
        return true;
    };
    private final Runnable resetDefaultText = this::updateText;

    public WebRadioLayout(Context context) {
        super(context);
        this.context = context;
        init();
    }

    public WebRadioLayout(final Context context, AttributeSet attrs) {
        super(context, attrs);
        this.context = context;
        init();
    }

    private void init() {
        settings = new Settings(context);
        stations = settings.getFavoriteRadioStations();

        inflate(context, R.layout.webradio_panel, this);
        volumeMutedIndicator = findViewById(R.id.web_radio_no_audio);
        spinner = findViewById(R.id.web_radio_progress_bar);
        textView = findViewById(R.id.web_radio_text_view);
        buttonSleepTimer = findViewById(R.id.web_radio_sleep_timer);

        initButtons();
        initVolumeMutedIndicator();
        initSpinner();
        initButtonSleepTimer();

        startLastActiveRadioStream();
        updateText();
    }

    private void initButtonSleepTimer() {
        buttonSleepTimer.setOnClickListener(view -> showSleepTimerDialog());
    }

    private void initSpinner() {
        spinner.setVisibility(View.VISIBLE);
    }

    private void initVolumeMutedIndicator() {
        volumeMutedIndicator.setOnClickListener(view -> {
            AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (audio == null) {
                return;
            }
            int newVolume = 0;
            if (isStreamMuted()) {
                int maxVol = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                newVolume = (currentVolume > -1) ? currentVolume : Math.round((float) maxVol * 0.1f);
                currentVolume = -1;
            } else {
                currentVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            }
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, newVolume, AudioManager.FLAG_SHOW_UI);
            updateVolumeMutedIndicator();
            notifyUserInteraction();
        });

        updateVolumeMutedIndicator();
    }

    public void initButtons() {
        Log.d(TAG, "initButtons");
        maxNumButtons = FavoriteRadioStations.getMaxNumEntries();

        for (int i = 0; i < maxNumButtons; i++) {
            int id = switch (i) {
                case 0 -> R.id.web_radio_button1;
                case 1 -> R.id.web_radio_button2;
                case 2 -> R.id.web_radio_button3;
                case 3 -> R.id.web_radio_button4;
                case 4 -> R.id.web_radio_button5;
                case 5 -> R.id.web_radio_button6;
                default -> 0;
            };
            Button btn = findViewById(id); // get the element
            btn.setVisibility(View.GONE);
            btn.setOnLongClickListener(buttonOnLongClickListener);
            btn.setOnClickListener(buttonOnClickListener);
        }

    }

    public void startLastActiveRadioStream() {
        if (RadioStreamService.isRunning) return;
        if (stations == null) {
            return;
        }

        if (stations.numAvailableStations() == 0) {
            showRadioStreamDialog(0);
            return;
        }

        int stationIndex = Settings.getLastActiveRadioStation(context);
        //start radio stream
        if (stations.get(stationIndex) != null) {
            toggleRadioStreamState(stationIndex);
        }
    }

    private void startRadioStreamOrShowDialog(final int stationIndex) {
        RadioStation station = null;
        if (stations != null) {
            station = stations.get(stationIndex);
        }
        if (station != null) {
            //start radio stream
            toggleRadioStreamState(stationIndex);
        } else {
            showRadioStreamDialog(stationIndex);
        }
    }

    private void showRadioStreamDialog(final int stationIndex) {
        RadioStreamDialogListener listener = new RadioStreamDialogListener() {
            @Override
            public void onRadioStreamSelected(RadioStation station) {
                // update station in settings
                if (settings != null) {
                    settings.persistFavoriteRadioStation(station, stationIndex);
                    stations = settings.getFavoriteRadioStations();
                }
                toggleRadioStreamState(stationIndex);
                hideSystemUI();
            }

            @Override
            public void onCancel() {
                hideSystemUI();
            }

            @Override
            public void onDelete(int stationIndex) {
                Log.i(TAG, "delete");
                if (activeStationIndex != null && stationIndex == activeStationIndex) {
                    stopRadioStream();
                }
                if (settings != null) {
                    settings.deleteFavoriteRadioStation(stationIndex);
                    stations = settings.getFavoriteRadioStations();
                }
                updateButtonState();
                hideSystemUI();
            }
        };

        RadioStation station = stations.get(stationIndex);
        String preferredCountry = null;
        if (station != null) {
            preferredCountry = station.countryCode;
        } else {
            for (int i = 0; i < stations.numAvailableStations(); i++) {
                RadioStation s = stations.get(i);
                if (s == null) {
                    continue;
                }
                preferredCountry = s.countryCode;
            }
            if (preferredCountry == null || preferredCountry.isEmpty()) {
                preferredCountry = java.util.Locale.getDefault().getCountry();
            }
        }
        RadioStreamDialogFragment.showDialog(
                (AppCompatActivity) getContext(), stationIndex, station, preferredCountry, listener
        );
    }

    private void hideSystemUI() {
        Utility.hideSystemUI(getContext());
    }

    private int lastButtonInUseIndex() {
        int lastIndex = -1;
        for (int i = 0; i < maxNumButtons; i++) {
            if (stations != null && stations.get(i) != null) {
                lastIndex = i;
            }
        }
        return lastIndex;
    }

    public int setAlpha(int color, int alpha) {
        int red = Color.red(color);
        int green = Color.green(color);
        int blue = Color.blue(color);
        return Color.argb(alpha, red, green, blue);
    }

    private void updateButtonState() {
        final int lastButtonInUseIndex = lastButtonInUseIndex();

        for (int i = 0; i < maxNumButtons; i++) {
            int id = switch (i) {
                case 0 -> R.id.web_radio_button1;
                case 1 -> R.id.web_radio_button2;
                case 2 -> R.id.web_radio_button3;
                case 3 -> R.id.web_radio_button4;
                case 4 -> R.id.web_radio_button5;
                case 5 -> R.id.web_radio_button6;
                default -> 0;
            };
            Button b = findViewById(id);
            if (b == null) {
                continue;
            }
            b.setVisibility(i <= lastButtonInUseIndex + 1 ? VISIBLE : GONE);
            final boolean active = (activeStationIndex != null && activeStationIndex == i);
            int color = active ? accentColor : textColor;

            b.setText(active ? "■" : String.valueOf(i + 1));
            b.setBackgroundResource(R.drawable.webradio_station_button_touch);
            Drawable border = b.getBackground();
            if (stations != null && stations.get(i) == null) {
                border.setAlpha(125);
                color = setAlpha(color, 125);
                b.setText(i <= lastButtonInUseIndex ? String.valueOf(i + 1) : "+");
            } else {
                border.setAlpha(255);
                color = setAlpha(color, 255);
            }
            b.setTextColor(color);
            border.setColorFilter((color == accentColor) ? new LightingColorFilter(accentColor, 1) : new LightingColorFilter(textColor, 1));
        }
        invalidate();
    }

    private void stopRadioStream() {
        if (RadioStreamService.streamingMode == RadioStreamService.StreamingMode.RADIO
                || RadioStreamService.getConnectingStationIndex() >= 0) {
            RadioStreamService.stop(context);
        }
    }

    public void setActiveStation(int stationIndex) {
        activeStationIndex = stationIndex > -1 ? stationIndex : null;
        updateButtonState();
    }

    private void toggleRadioStreamState(final int radioStationIndex) {
        boolean wasAlreadyPlaying = false;
        if (RadioStreamService.streamingMode == RadioStreamService.StreamingMode.RADIO) {
            stopRadioStream();
            wasAlreadyPlaying = true;
        }

        if (settings.radioStreamActivateWiFi && !Utility.hasNetworkConnection(context)) {
            RadioStreamService.startManualRadioStream(context, radioStationIndex);
            return;
        }

        if (Utility.hasNetworkConnection(context)) {
            // is stream was already playing before, don't ask again? (but what if user switched from Wi-Fi to 3g since stream start?)
            if (Utility.hasFastNetworkConnection(context) || wasAlreadyPlaying) {
                RadioStreamService.startManualRadioStream(context, radioStationIndex);
            } else {
                new AlertDialog.Builder(context, R.style.DialogTheme)
                        .setTitle(R.string.message_mobile_data_connection)
                        .setMessage(R.string.message_mobile_data_connection_confirmation)
                        .setNegativeButton(android.R.string.cancel, (dialogInterface, i) -> hideSystemUI())
                        .setIcon(R.drawable.ic_attention)
                        .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                            RadioStreamService.startManualRadioStream(context, radioStationIndex);
                            hideSystemUI();
                        })
                        .show();
            }

        } else { // no network connection
            Toast.makeText(context, R.string.message_no_data_connection, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        AppEventBus.addListener(eventListener);
        updateText();
        registerAudioVolumeContentObserver();
    }

    private void registerAudioVolumeContentObserver() {
        audioVolumeContentObserver = new AudioVolumeContentObserver(context, new Handler(Looper.getMainLooper()));
        context.getContentResolver().registerContentObserver(android.provider.Settings.System.CONTENT_URI, true, audioVolumeContentObserver);
    }

    private void unregisterAudioVolumeContentObserver() {

        if (audioVolumeContentObserver != null) {
            context.getContentResolver().unregisterContentObserver(audioVolumeContentObserver);
            audioVolumeContentObserver = null;
        }

    }

    public void setUserInteractionObserver(UserInteractionObserver o) {
        userInteractionObserver = o;
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        AppEventBus.removeListener(eventListener);
        handler.removeCallbacks(resetDefaultText);
        unregisterAudioVolumeContentObserver();
    }

    public void setCustomColor(int accentColor, int textColor) {
        this.accentColor = accentColor;
        this.textColor = textColor;

        GradientDrawable border = new GradientDrawable();
        border.setColor(Color.parseColor("#AA212121"));
        border.setCornerRadii(new float[]{30, 30, 30, 30, 0, 0, 0, 0});
        setBackground(border);

        buttonSleepTimer.setColorFilter(
                RadioStreamService.isSleepTimeSet() ? this.accentColor : this.textColor,
                PorterDuff.Mode.SRC_ATOP
        );
        volumeMutedIndicator.setColorFilter(
                isStreamMuted() ? accentColor : textColor,
                PorterDuff.Mode.SRC_ATOP
        );
        textView.setTextColor(textColor);

        updateButtonState();

        if (spinner != null) {
            Drawable drawable = spinner.getIndeterminateDrawable();
            if (drawable != null) {
                drawable.setColorFilter(new PorterDuffColorFilter(accentColor, PorterDuff.Mode.SRC_ATOP));
            }
        }
    }

    private boolean isStreamMuted() {
        AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audio == null) {
            return false;
        }

        int currentVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        return currentVolume == 0;
    }

    private void showSleepTimerDialog() {
        FragmentManager fm = ((AppCompatActivity) getContext()).getSupportFragmentManager();
        SleepTimerDialogFragment dialog = new SleepTimerDialogFragment();
        dialog.show(fm, "sleep_timer");
    }

    public void setLocked(boolean locked) {
        this.locked = locked;
    }

    protected void updateText() {
        if (textView == null) return;

        int radioStationIndex = RadioStreamService.getCurrentRadioStationIndex();
        RadioStation station = RadioStreamService.getCurrentRadioStation();

        int connectingIndex = RadioStreamService.getConnectingStationIndex();
        int failedIndex = RadioStreamService.getFailedStationIndex();
        if (connectingIndex >= 0 || failedIndex >= 0) {
            int selectedIndex = connectingIndex >= 0 ? connectingIndex : failedIndex;
            RadioStation selected = settings.getFavoriteRadioStation(selectedIndex);
            if (selected != null) {
                textView.setText(connectingIndex >= 0 ? selected.name
                        : context.getString(R.string.radio_connection_failed, selected.name));
            }
            showConnectingHint = connectingIndex >= 0;
            setActiveStation(connectingIndex);
        } else if (RadioStreamService.streamingMode == RadioStreamService.StreamingMode.RADIO) {
            if (radioStationIndex >= 0 && station != null) {
                textView.setText(Utility.isEmpty(metaTitle) ? station.name : metaTitle);
                setActiveStation(radioStationIndex);
            }
        } else {
            textView.setText("");
        }
        if (spinner != null) {
            spinner.setVisibility(showConnectingHint ? View.VISIBLE : View.GONE);
        }
        updateVolumeMutedIndicator();
        buttonSleepTimer.setVisibility(RadioStreamService.isRunning ? VISIBLE : INVISIBLE);
        volumeMutedIndicator.setVisibility(RadioStreamService.isRunning ? VISIBLE : INVISIBLE);
    }

    private void showMetaTitle(final String metaTitle) {
        Log.i(TAG, "showMetaTitle");
        setShowConnectingHint(false);
        if (metaTitle != null && !metaTitle.isEmpty()) {

            // use handler.post to update text, otherwise updated text doesn't show up sometimes
            // (e.g. on update after panel becomes visible)
            handler.post(() -> textView.setText(metaTitle));

            // switch back to radio name after x seconds
            handler.removeCallbacks(resetDefaultText);
            handler.postDelayed(resetDefaultText, 5000);
        }
    }

    private void setShowConnectingHint(boolean showConnectingHint) {
        this.showConnectingHint = showConnectingHint;
        spinner.setVisibility(showConnectingHint ? View.VISIBLE : View.GONE);
        invalidate();
    }

    @Override
    public void setClickable(boolean clickable) {

        Log.i(TAG, "setClickable: " + clickable);
        super.setClickable(clickable);

        for (int i = 0; i < getChildCount(); i++) {
            View view = getChildAt(i);
            view.setClickable(clickable);
        }
        // The title has no action; let touches reach the enlarged station buttons behind it.
        textView.setClickable(false);
    }

    private void updateVolumeMutedIndicator() {
        updateVolumeMutedIndicatorVisibility();
    }

    private void updateVolumeMutedIndicatorVisibility() {
        Log.d(TAG, "updateVolumeMutedIndicatorVisibility: " + volumeMutedIndicator);
        if (volumeMutedIndicator != null) {
            volumeMutedIndicator.setColorFilter(
                    isStreamMuted() ? accentColor : textColor,
                    PorterDuff.Mode.SRC_ATOP
            );
        }
        invalidate();
    }

    private void notifyUserInteraction() {
        if (userInteractionObserver != null) {
            userInteractionObserver.notifyAction();
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        notifyUserInteraction();
        return false;
    }


    class AudioVolumeContentObserver extends ContentObserver {

        private boolean wasMuted;

        AudioVolumeContentObserver(Context context, Handler handler) {
            super(handler);
            AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            int previousVolume = -1;
            if (audio != null) {
                previousVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            }
            wasMuted = previousVolume == 0;
        }

        @Override
        public void onChange(boolean selfChange) {
            super.onChange(selfChange);

            Log.d(TAG, "volume changed");
            if (wasMuted != isStreamMuted()) {
                updateVolumeMutedIndicatorVisibility();
            }
            wasMuted = isStreamMuted();
        }
    }
}
