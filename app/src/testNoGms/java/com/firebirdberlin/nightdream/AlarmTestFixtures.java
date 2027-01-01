/*
 * NightDream
 * Copyright (C) 2027 Stefan Fruhner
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

package com.firebirdberlin.nightdream;

import android.content.Context;

import androidx.annotation.NonNull;

public final class AlarmTestFixtures {
    private AlarmTestFixtures() {
    }

    public static void clearAlarmDatabase(@NonNull Context context) {
        DataSource db = new DataSource(context);
        try {
            db.open();
            db.dropData();
        } finally {
            db.close();
        }
    }
}
