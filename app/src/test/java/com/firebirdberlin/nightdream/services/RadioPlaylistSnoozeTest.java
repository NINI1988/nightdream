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

import com.firebirdberlin.radiostreamapi.models.FavoriteRadioStations;
import com.firebirdberlin.radiostreamapi.models.RadioStation;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class RadioPlaylistSnoozeTest {
    @Test
    public void findsLiveStationAcrossEmptySlots() {
        FavoriteRadioStations stations = new FavoriteRadioStations();
        stations.set(4, station("live", -1));
        assertEquals(4, RadioPlaylistSnooze.findLiveStationIndex(stations, "live"));
    }

    @Test
    public void neverSelectsAnotherPlaylistWithTheSameStream() {
        FavoriteRadioStations stations = new FavoriteRadioStations();
        stations.set(0, station("live", 5));
        stations.set(3, station("live", -1));
        assertEquals(3, RadioPlaylistSnooze.findLiveStationIndex(stations, "live"));
    }

    @Test
    public void removedSourceDoesNotSelectAnUnrelatedStation() {
        FavoriteRadioStations stations = new FavoriteRadioStations();
        stations.set(0, station("other", -1));
        stations.set(1, station("live", 0));
        assertEquals(-1, RadioPlaylistSnooze.findLiveStationIndex(stations, "live"));
    }

    @Test
    public void missingStreamDoesNotMatchAnEmptySlotOrStation() {
        FavoriteRadioStations stations = new FavoriteRadioStations();
        stations.set(1, station(null, -1));
        assertEquals(-1, RadioPlaylistSnooze.findLiveStationIndex(stations, null));
    }

    private RadioStation station(String stream, int introMinutes) {
        RadioStation station = new RadioStation();
        station.stream = stream;
        station.playlistIntroMinutes = introMinutes;
        return station;
    }
}
