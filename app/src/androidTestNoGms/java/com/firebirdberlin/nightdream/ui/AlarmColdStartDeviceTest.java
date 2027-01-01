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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.SystemClock;
import android.widget.TextView;

import androidx.test.platform.app.InstrumentationRegistry;

import com.firebirdberlin.nightdream.DataSource;
import com.firebirdberlin.nightdream.NightDreamActivity;
import com.firebirdberlin.nightdream.R;
import com.firebirdberlin.nightdream.Utility;
import com.firebirdberlin.nightdream.models.SimpleTime;
import com.firebirdberlin.nightdream.receivers.WakeUpReceiver;

import org.junit.Test;

import java.util.Calendar;
import java.util.concurrent.atomic.AtomicReference;

public class AlarmColdStartDeviceTest {
    @Test
    public void coldStartShowsSavedAlarmWithIcon() {
        Instrumentation test = InstrumentationRegistry.getInstrumentation();
        Context context = test.getTargetContext();
        assertTrue(context.getPackageName().endsWith(".alarmtests"));
        DataSource db = new DataSource(context);
        db.open();
        SimpleTime fixture = null;
        Activity activity = null;
        try {
            // Leave the in-memory schedule empty until the activity loads the saved alarm.
            if (db.getNextAlarmToSchedule() == null) {
                fixture = new SimpleTime(System.currentTimeMillis() + 7200000L);
                fixture.isActive = true;
                for (int day = Calendar.SUNDAY; day <= Calendar.SATURDAY; day++) {
                    fixture.addRecurringDay(day);
                }
                db.save(fixture);
            }
            SimpleTime next = db.getNextAlarmToSchedule();
            assertNotNull(next);
            String expected = Utility.getTimeFormatted(context, next.getCalendar());
            activity = test.startActivitySync(new Intent(context, NightDreamActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            assertVisibleAlarm(test, activity, expected);
        } finally {
            if (activity != null) {
                test.runOnMainSync(activity::finish);
            }
            if (fixture != null) {
                db.delete(fixture);
                WakeUpReceiver.schedule(context, db);
            }
            db.close();
        }
    }

    private void assertVisibleAlarm(Instrumentation test, Activity activity, String expected) {
        AtomicReference<String> visibleTime = new AtomicReference<>();
        long deadline = SystemClock.elapsedRealtime() + 10000L;
        do {
            test.runOnMainSync(() -> {
                BottomPanelLayout panel = activity.findViewById(R.id.bottomPanel);
                AlarmClock clock = panel.getAlarmClock();
                TextView label = (TextView) clock.getChildAt(1);
                if (panel.isBlocking() && label.getGlobalVisibleRect(new Rect())
                        && label.getCompoundDrawablesRelative()[0] != null) {
                    visibleTime.set(label.getText().toString());
                }
            });
            if (expected.equals(visibleTime.get())) return;
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime() < deadline);
        assertEquals("Visible alarm time with icon", expected, visibleTime.get());
    }
}
