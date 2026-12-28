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
import com.firebirdberlin.nightdream.SettingsTest.TestSharedPreferences;

import org.junit.Assert;
import org.junit.Test;

public class BrightnessGestureTest {
    private final Settings settings = new Settings(new TestSharedPreferences());

    @Test
    public void touchKeepsMinimumBrightnessUntilAlarmStops() {
        settings.autoBrightness = false;
        settings.setNightModeBrightness(-1f);
        Assert.assertFalse(BrightnessGesture.boostOnTap(true, true, true));
        Assert.assertEquals(0.5f, BrightnessGesture.minimumBrightness(settings, true), 0f);
        Assert.assertEquals(0.001f, BrightnessGesture.minimumBrightness(settings, false), 0f);
    }

    @Test
    public void onlyVisibleControlsAtNightAllowBoost() {
        Assert.assertFalse(BrightnessGesture.boostOnTap(true, false, false));
        Assert.assertTrue(BrightnessGesture.boostOnTap(true, true, false));
        Assert.assertFalse(BrightnessGesture.boostOnTap(false, true, false));
        Assert.assertFalse(BrightnessGesture.boostOnTap(true, true, true));
        Assert.assertEquals(BrightnessGesture.Target.DAY, BrightnessGesture.select(false, true));
        Assert.assertEquals(BrightnessGesture.Target.NIGHT, BrightnessGesture.select(true, false));
        Assert.assertEquals(BrightnessGesture.Target.TAP, BrightnessGesture.select(true, true));
    }

    @Test
    public void previewAndReturnDoNotWriteIntermediateValues() {
        settings.setBrightnessOffset(0.6f);
        settings.setNightModeBrightness(0.1f);
        BrightnessGesture gesture = new BrightnessGesture(BrightnessGesture.Target.DAY, settings);
        gesture.move(-0.55f);
        Assert.assertEquals(0.05f, gesture.value(), 0.001f);
        Assert.assertEquals(0.6f, settings.getBrightnessOffset(), 0.001f);
        Assert.assertEquals(0.1f, settings.getNightModeBrightness(), 0.001f);
        gesture.move(0.55f);
        gesture.commit(settings);
        Assert.assertEquals(0.6f, settings.getBrightnessOffset(), 0.001f);
        Assert.assertEquals(0.1f, settings.getNightModeBrightness(), 0.001f);
    }

    @Test
    public void eachGestureWritesOnlyItsOwnTarget() {
        settings.setBrightnessOffset(0.6f);
        settings.setNightModeBrightness(0.1f);
        settings.setTapBrightness(0.4f);
        BrightnessGesture day = new BrightnessGesture(BrightnessGesture.Target.DAY, settings);
        day.move(-0.7f);
        day.commit(settings);
        Assert.assertEquals(-0.1f, settings.getBrightnessOffset(), 0.001f);
        Assert.assertEquals(0.1f, settings.getNightModeBrightness(), 0.001f);
        BrightnessGesture night = new BrightnessGesture(BrightnessGesture.Target.NIGHT, settings);
        night.move(0.2f);
        night.commit(settings);
        Assert.assertEquals(0.4f, settings.getTapBrightness(), 0.001f);
        BrightnessGesture tap = new BrightnessGesture(BrightnessGesture.Target.TAP, settings);
        tap.move(0.2f);
        tap.commit(settings);
        Assert.assertEquals(-0.1f, settings.getBrightnessOffset(), 0.001f);
        Assert.assertEquals(0.3f, settings.getNightModeBrightness(), 0.001f);
        Assert.assertEquals(0.6f, settings.getTapBrightness(), 0.001f);
    }

    @Test
    public void lowerTapValueSurvivesUntilExplicitlyRaised() {
        settings.setNightModeBrightness(0.5f);
        settings.setTapBrightness(0.1f);
        BrightnessGesture tap = new BrightnessGesture(BrightnessGesture.Target.TAP, settings);
        tap.move(-0.2f);
        Assert.assertEquals(0.5f, tap.value(), 0.001f);
        tap.commit(settings);
        Assert.assertEquals(0.1f, settings.getTapBrightness(), 0.001f);
        settings.setNightModeBrightness(0f);
        Assert.assertEquals(0.1f, BrightnessGesture.read(tap.target, settings), 0.001f);
    }
}
