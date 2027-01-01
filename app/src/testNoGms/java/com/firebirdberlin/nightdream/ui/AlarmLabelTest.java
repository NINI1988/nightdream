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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.AlarmManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.fragment.app.FragmentActivity;

import com.firebirdberlin.nightdream.AlarmTestFixtures;
import com.firebirdberlin.nightdream.DataSource;
import com.firebirdberlin.nightdream.R;
import com.firebirdberlin.nightdream.SetAlarmClockActivity;
import com.firebirdberlin.nightdream.Settings;
import com.firebirdberlin.nightdream.Utility;
import com.firebirdberlin.nightdream.models.SimpleTime;
import com.firebirdberlin.nightdream.services.AlarmHandlerService;
import com.firebirdberlin.nightdream.services.AlarmService;
import com.firebirdberlin.nightdream.services.RadioStreamService;
import com.firebirdberlin.nightdream.services.SqliteIntentService;
import com.firebirdberlin.nightdream.viewmodels.AlarmClockViewModel;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.util.Calendar;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AlarmLabelTest {
    @Before
    @After
    public void resetAlarmState() {
        AlarmService.isRunning = false;
        RadioStreamService.streamingMode = RadioStreamService.StreamingMode.INACTIVE;
        Context context = RuntimeEnvironment.getApplication();
        AlarmHandlerService.cancel(context);
        AlarmTestFixtures.clearAlarmDatabase(context);
        AlarmClockViewModel.setNextAlarm(null);
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test
    public void cancelledSwipePreservesAlarmScheduledDuringPreview() {
        try (ActivityController<FragmentActivity> host =
                     Robolectric.buildActivity(FragmentActivity.class).setup()) {
            FragmentActivity context = host.get();
            AlarmClockView view = new AlarmClockView(context);
            view.setClickable(true);
            view.setUseAlarmSwipeGesture(true, Settings.ALARM_SWIPE_MODE_ALARM);
            view.layout(0, 0, 640, 120);
            Bitmap bitmap = Bitmap.createBitmap(640, 120, Bitmap.Config.ARGB_8888);
            view.draw(new Canvas(bitmap));
            bitmap.recycle();
            int x = view.touch_zone_radius / 2;
            swipe(view, MotionEvent.ACTION_DOWN, x);
            assertTrue(view.isInteractive());
            swipe(view, MotionEvent.ACTION_MOVE, 320);
            assertTrue(view.isUserChangesAlarmTime());

            SimpleTime next = new SimpleTime(System.currentTimeMillis() + 3600000L);
            next.isActive = true;
            DataSource db = new DataSource(context);
            db.open();
            try {
                db.save(next);
            } finally {
                db.close();
            }
            SqliteIntentService.scheduleAlarm(context);
            shadowOf(Looper.getMainLooper()).idle();
            view.updateTime(next);
            AlarmManager manager = context.getSystemService(AlarmManager.class);
            assertNotNull(manager.getNextAlarmClock());
            assertEquals(next.getMillis(), manager.getNextAlarmClock().getTriggerTime());
            swipe(view, MotionEvent.ACTION_MOVE, 360);
            swipe(view, MotionEvent.ACTION_CANCEL, 360);
            shadowOf(Looper.getMainLooper()).idle();

            assertNotNull(manager.getNextAlarmClock());
            assertEquals(next.getMillis(), manager.getNextAlarmClock().getTriggerTime());
            assertEquals(Utility.getTimeFormatted(context, next.getCalendar()),
                    view.getAlarmTimeFormatted());
        }
    }

    private void swipe(AlarmClockView view, int action, float x) {
        MotionEvent event = MotionEvent.obtain(0, 0, action, x, view.getHeight() - 1, 0);
        try {
            view.onTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    private AlarmClock attachClock(FragmentActivity context) {
        BottomPanelLayout panel = new BottomPanelLayout(context);
        panel.setActivePanel(BottomPanelLayout.Panel.ALARM_CLOCK);
        context.setContentView(panel);
        return panel.getAlarmClock();
    }

    @Test
    public void reattachingClockKeepsLatestScheduleAndSeparatesRingingAlarm() {
        try (ActivityController<FragmentActivity> host =
                     Robolectric.buildActivity(FragmentActivity.class).setup()) {
            FragmentActivity context = host.get();
            SimpleTime next = new SimpleTime(9, 45);
            next.isActive = true;
            AlarmClockViewModel.setNextAlarm(next);
            AlarmClock clock = attachClock(context);
            TextView label = (TextView) clock.getChildAt(1);
            shadowOf(Looper.getMainLooper()).idle();
            String expected = Utility.getTimeFormatted(context, next.getCalendar());
            assertEquals(expected, label.getText().toString());

            SimpleTime ringing = new SimpleTime(7, 0);
            ringing.name = "Morning";
            AlarmService.isRunning = true;
            AlarmHandlerService.setCurrentlyActiveAlarm(ringing);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(ringing.name, label.getText().toString());
            assertEquals(next, clock.getAlarmClockView().time);

            context.setContentView(new View(context));
            AlarmService.isRunning = false;
            AlarmHandlerService.setCurrentlyActiveAlarm(null);
            context.setContentView((View) clock.getParent());
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(expected, label.getText().toString());
        }
    }

    @Test
    public void snoozingShowsTheNewAndroidAlarmTime() {
        try (ActivityController<FragmentActivity> host =
                     Robolectric.buildActivity(FragmentActivity.class).setup()) {
            FragmentActivity context = host.get();
            AlarmClock clock = attachClock(context);
            SimpleTime ringing = new SimpleTime(7, 0);
            ringing.name = "Morning";
            try {
                AlarmService.isRunning = true;
                AlarmHandlerService.setCurrentlyActiveAlarm(ringing);
                shadowOf(Looper.getMainLooper()).idle();
                AlarmHandlerService.snooze(context);
                AlarmService.isRunning = false;
                shadowOf(Looper.getMainLooper()).idle();

                AlarmManager manager = context.getSystemService(AlarmManager.class);
                assertNotNull(manager.getNextAlarmClock());
                Calendar scheduled = Calendar.getInstance();
                scheduled.setTimeInMillis(manager.getNextAlarmClock().getTriggerTime());
                TextView label = (TextView) clock.getChildAt(1);
                assertEquals(Utility.getTimeFormatted(context, scheduled),
                        label.getText().toString());
                assertEquals(View.VISIBLE, label.getVisibility());
            } finally {
                AlarmService.isRunning = false;
                AlarmHandlerService.cancel(context);
            }
        }
    }

    @Test
    public void stoppingLastAlarmHidesTimeAndIcon() {
        try (ActivityController<FragmentActivity> host =
                     Robolectric.buildActivity(FragmentActivity.class).setup()) {
            FragmentActivity context = host.get();
            AlarmClock clock = attachClock(context);
            SimpleTime alarm = new SimpleTime(7, 0);
            alarm.name = "Morning";
            AlarmHandlerService.setCurrentlyActiveAlarm(alarm);
            AlarmService.isRunning = true;
            try {
                shadowOf(Looper.getMainLooper()).idle();
                TextView label = (TextView) clock.getChildAt(1);
                assertEquals(alarm.name, label.getText().toString());
                AlarmHandlerService.stop(context);
                AlarmService.isRunning = false;
                shadowOf(Looper.getMainLooper()).idle();

                assertNull(context.getSystemService(AlarmManager.class).getNextAlarmClock());
                assertEquals("", label.getText().toString());
                assertEquals(View.GONE, label.getVisibility());
            } finally {
                AlarmService.isRunning = false;
                AlarmHandlerService.cancel(context);
            }
        }
    }

    @Test
    public void stoppingDailyAlarmKeepsScheduledTimeVisible() {
        try (ActivityController<FragmentActivity> host =
                     Robolectric.buildActivity(FragmentActivity.class).setup()) {
            FragmentActivity context = host.get();
            SimpleTime alarm = new SimpleTime(System.currentTimeMillis() - 60000L);
            alarm.isActive = true;
            for (int day = Calendar.SUNDAY; day <= Calendar.SATURDAY; day++) {
                alarm.addRecurringDay(day);
            }
            DataSource db = new DataSource(context);
            db.open();
            try {
                db.save(alarm);
            } finally {
                db.close();
            }

            SqliteIntentService.scheduleAlarm(context);
            AlarmClock clock = attachClock(context);
            AlarmHandlerService.setCurrentlyActiveAlarm(alarm);
            AlarmService.isRunning = true;
            try {
                shadowOf(Looper.getMainLooper()).idle();
                AlarmHandlerService.stop(context);
                AlarmService.isRunning = false;
                shadowOf(Looper.getMainLooper()).idle();

                AlarmManager manager = context.getSystemService(AlarmManager.class);
                assertNotNull(manager.getNextAlarmClock());
                assertEquals(alarm.getMillis(), manager.getNextAlarmClock().getTriggerTime());
                TextView label = (TextView) clock.getChildAt(1);
                assertEquals(Utility.getTimeFormatted(context, alarm.getCalendar()),
                        label.getText().toString());
                assertEquals(View.VISIBLE, label.getVisibility());
            } finally {
                AlarmService.isRunning = false;
                AlarmHandlerService.cancel(context);
            }
        }
    }

    @Test
    public void tappingTimeRevealsOnlyTheDisplayedAlarm() {
        try (ActivityController<Activity> host =
                     Robolectric.buildActivity(Activity.class).setup()) {
            Activity context = host.get();
            DataSource db = new DataSource(context);
            db.open();
            long now = System.currentTimeMillis();
            SimpleTime alarm = new SimpleTime(now + 3600000L);
            alarm.isActive = true;
            try {
                for (int i = 0; i < 10; i++) {
                    db.save(new SimpleTime(now + (i + 1) * 60000L));
                }
                db.save(new SimpleTime(now + 3600000L));
                db.save(alarm);
            } finally {
                db.close();
            }

            AlarmClock clock = new AlarmClock(context);
            clock.setClickable(true);
            clock.updateTime(alarm);
            clock.getAlarmClockView().postAlarmTime();
            View label = clock.getChildAt(1);
            tap(label, MotionEvent.ACTION_DOWN);
            tap(label, MotionEvent.ACTION_UP);
            Intent intent = shadowOf(context).getNextStartedActivity();
            try (ActivityController<SetAlarmClockActivity> screen =
                         Robolectric.buildActivity(SetAlarmClockActivity.class, intent).setup()) {
                LinearLayout list = screen.get().findViewById(R.id.scroll_view);
                View viewport = (View) list.getParent();
                viewport.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY));
                viewport.layout(0, 0, 800, 480);
                list.getViewTreeObserver().dispatchOnPreDraw();
                View target = null;
                for (int i = 0; i < list.getChildCount(); i++) {
                    View row = list.getChildAt(i);
                    SimpleTime entry = (SimpleTime) row.findViewById(R.id.timeView).getTag();
                    boolean selected = entry.id == alarm.id;
                    assertEquals(selected ? View.VISIBLE : View.GONE,
                            row.findViewById(R.id.secondaryLayout).getVisibility());
                    if (selected) {
                        target = row;
                    }
                }
                assertNotNull(target);
                assertTrue(viewport.getScrollY() > 0);
                assertTrue(target.getTop() >= viewport.getScrollY());
                assertTrue(target.getTop() < viewport.getScrollY() + viewport.getHeight());
            }
        }
    }

    private void tap(View label, int action) {
        MotionEvent event = MotionEvent.obtain(0, 0, action, 1, 1, 0);
        label.dispatchTouchEvent(event);
        event.recycle();
    }

    @Test
    public void normalLaunchKeepsAlarmsCollapsed() {
        DataSource db = new DataSource(RuntimeEnvironment.getApplication());
        db.save(new SimpleTime(7, 0));
        db.close();
        try (ActivityController<SetAlarmClockActivity> screen =
                     Robolectric.buildActivity(SetAlarmClockActivity.class).setup()) {
            View details = screen.get().findViewById(R.id.secondaryLayout);
            assertEquals(View.GONE, details.getVisibility());
        }
    }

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
            AlarmHandlerService.setCurrentlyActiveAlarm(alarm);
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
            AlarmHandlerService.setCurrentlyActiveAlarm(null);
        }
        clock.getAlarmClockView().postAlarmTime();
        assertEquals(View.VISIBLE, label.getVisibility());
        assertEquals(nextTime, label.getText().toString());
    }
}
