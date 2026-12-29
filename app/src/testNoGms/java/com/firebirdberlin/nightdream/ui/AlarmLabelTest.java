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

import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.view.View;
import android.widget.TextView;

import com.firebirdberlin.nightdream.events.AppEventBus;
import com.firebirdberlin.nightdream.events.OnAlarmStarted;
import com.firebirdberlin.nightdream.models.SimpleTime;
import com.firebirdberlin.nightdream.services.AlarmService;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AlarmLabelTest {
    @Test
    public void labelIsOptionalOnlyWhileRinging() {
        Context context = RuntimeEnvironment.getApplication();
        SimpleTime alarm = new SimpleTime(7, 0);
        alarm.name = "Morning";
        alarm.isActive = true;
        AlarmClock clock = new AlarmClock(context);
        TextView label = (TextView) clock.getChildAt(1);
        clock.updateTime(alarm);
        clock.getAlarmClockView().postAlarmTime();
        clock.setUseAlarmStopSlider(true);
        assertEquals(View.VISIBLE, label.getVisibility());
        String nextTime = label.getText().toString();

        try {
            AlarmService.isRunning = true;
            AppEventBus.postSticky(new OnAlarmStarted(alarm));
            clock.getAlarmClockView().postAlarmTime();
            assertEquals(View.GONE, label.getVisibility());
            clock.setShowRingingAlarmLabel(true);
            assertEquals(View.VISIBLE, label.getVisibility());
            assertEquals(alarm.name, label.getText().toString());
            clock.setShowRingingAlarmLabel(false);
            clock.setUseAlarmStopSlider(false);
            assertEquals(View.GONE, label.getVisibility());
        } finally {
            AlarmService.isRunning = false;
            AppEventBus.removeStickyEvent(OnAlarmStarted.class);
        }
        clock.getAlarmClockView().postAlarmTime();
        assertEquals(View.VISIBLE, label.getVisibility());
        assertEquals(nextTime, label.getText().toString());
    }
}
