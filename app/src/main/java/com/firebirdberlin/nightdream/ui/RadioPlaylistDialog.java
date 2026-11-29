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

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.NumberPicker;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.firebirdberlin.nightdream.R;
import com.firebirdberlin.nightdream.Utility;
import com.firebirdberlin.radiostreamapi.AntenneMuensterPlaylist;
import com.firebirdberlin.radiostreamapi.models.RadioStation;

import java.util.UUID;

public final class RadioPlaylistDialog {
    private RadioPlaylistDialog() {
    }

    @NonNull
    public static AlertDialog create(@NonNull Context context, @Nullable RadioStation persisted,
                                    @NonNull RadioStreamDialogListener listener, int stationIndex) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context, R.style.DialogTheme);
        View view = LayoutInflater.from(builder.getContext())
                .inflate(R.layout.radio_playlist_dialog, null);
        EditText name = view.findViewById(R.id.playlist_name);
        NumberPicker minutes = view.findViewById(R.id.playlist_minutes);
        minutes.setMinValue(0);
        minutes.setMaxValue(180);
        minutes.setWrapSelectorWheel(false);
        minutes.setValue(persisted == null ? 5 : Math.max(0,
                Math.min(180, persisted.playlistIntroMinutes)));
        name.setText(persisted == null
                ? context.getString(R.string.radio_playlist_name) : persisted.name);
        builder.setTitle(R.string.radio_playlist_add)
                .setView(view)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    view.clearFocus();
                    RadioStation station = new RadioStation();
                    station.uuid = persisted == null
                            ? UUID.randomUUID().toString() : persisted.uuid;
                    String title = name.getText().toString().trim();
                    station.name = Utility.isEmpty(title)
                            ? context.getString(R.string.radio_playlist_name) : title;
                    station.countryCode = "DE";
                    station.stream = AntenneMuensterPlaylist.LIVE_URL;
                    station.favIcon = "";
                    station.isUserDefinedStreamUrl = true;
                    station.playlistIntroMinutes = minutes.getValue();
                    listener.onRadioStreamSelected(station);
                });
        if (persisted != null) {
            builder.setNeutralButton(R.string.delete,
                    (dialog, which) -> listener.onDelete(stationIndex));
        }
        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(ignored -> {
            Window window = dialog.getWindow();
            if (window == null) return;
            int availableWidth = context.getResources().getDisplayMetrics().widthPixels
                    - Utility.dpToPx(context, 48);
            int width = Math.min(availableWidth, Utility.dpToPx(context, 600));
            window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        });
        return dialog;
    }
}
