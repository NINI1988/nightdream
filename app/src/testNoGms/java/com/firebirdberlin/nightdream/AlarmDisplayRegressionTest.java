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

package com.firebirdberlin.nightdream;

import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.os.Looper;

import com.firebirdberlin.nightdream.services.AlarmService;
import com.firebirdberlin.nightdream.services.RadioStreamService;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;
import java.util.Calendar;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@LooperMode(LooperMode.Mode.PAUSED)
public class AlarmDisplayRegressionTest {
    @Before
    public void setUp() {
        resetAlarmState();
    }

    @After
    public void tearDown() {
        resetAlarmState();
    }

    @Test
    public void scheduledShutdownClosesDisplayWithoutRunningAlarm() {
        NightDreamActivity activity = scheduleDisplayShutdown();

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));

        assertTrue("Automatic shutdown must still work when no alarm is ringing",
                activity.isFinishing());
    }

    private NightDreamActivity scheduleDisplayShutdown() {
        // Test the shutdown timer in isolation from sensors, weather and the clock UI.
        NightDreamActivity activity = Robolectric.buildActivity(NightDreamActivity.class).get();
        Calendar shutdown = Calendar.getInstance();
        shutdown.setTimeInMillis(System.currentTimeMillis() + 1000L);
        ReflectionHelpers.callInstanceMethod(activity, "scheduleShutdown",
                ReflectionHelpers.ClassParameter.from(Calendar.class, shutdown));
        return activity;
    }

    private void resetAlarmState() {
        AlarmService.isRunning = false;
        RadioStreamService.isRunning = false;
        RadioStreamService.alarmIsRunning = false;
        RadioStreamService.streamingMode = RadioStreamService.StreamingMode.INACTIVE;
    }
}
