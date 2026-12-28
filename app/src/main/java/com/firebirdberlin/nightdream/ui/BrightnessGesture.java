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

import com.firebirdberlin.nightdream.Settings;

class BrightnessGesture {
    enum Target {
        DAY, NIGHT, TAP
    }

    final Target target;
    private final float initial;
    private final float minimum;
    private float distance;
    private float value;

    static float minimumBrightness(Settings settings, boolean alarmRunning) {
        if (alarmRunning) return 0.5f;
        // A value of zero turns off the display on some devices.
        if (!settings.autoBrightness) return 0.001f;
        return Math.max(0.001f, Math.min(settings.getNightModeBrightness(), 0.1f));
    }

    static boolean boostOnTap(boolean night, boolean controlsAtDown, boolean alarm) {
        return night && controlsAtDown && !alarm;
    }

    static Target select(boolean night, boolean boosted) {
        if (!night) return Target.DAY;
        return boosted ? Target.TAP : Target.NIGHT;
    }

    BrightnessGesture(Target target, Settings settings) {
        this.target = target;
        minimum = target == Target.TAP ? settings.getNightModeBrightness() : -1f;
        initial = read(target, settings);
        value = initial;
    }

    static float read(Target target, Settings settings) {
        switch (target) {
            case TAP:
                return Math.max(settings.getNightModeBrightness(), settings.getTapBrightness());
            case NIGHT:
                return settings.getNightModeBrightness();
            default:
                return settings.getBrightnessOffset();
        }
    }

    float value() {
        return value;
    }

    void move(float delta) {
        distance += delta;
        value = Math.max(minimum, Math.min(1f, initial + distance));
    }

    void commit(Settings settings) {
        int percent = Math.round(value * 100);
        if (percent == Math.round(initial * 100)) return;
        float result = percent / 100f;
        switch (target) {
            case TAP:
                settings.setTapBrightness(Math.max(minimum, result));
                break;
            case NIGHT:
                settings.setNightModeBrightness(result);
                break;
            case DAY:
                settings.setBrightnessOffset(result);
                break;
        }
    }
}
