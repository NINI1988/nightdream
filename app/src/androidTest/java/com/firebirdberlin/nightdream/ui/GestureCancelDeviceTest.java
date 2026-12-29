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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import androidx.test.platform.app.InstrumentationRegistry;

import com.firebirdberlin.nightdream.NightDreamActivity;
import com.firebirdberlin.nightdream.R;
import com.firebirdberlin.nightdream.Settings;
import com.firebirdberlin.nightdream.Utility;
import com.firebirdberlin.nightdream.services.AlarmService;

import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.function.BiConsumer;

public class GestureCancelDeviceTest {
    private final Instrumentation test = InstrumentationRegistry.getInstrumentation();
    private final Context context = test.getTargetContext();

    private static class TestClock extends AlarmClockView {
        int snoozes;
        int stops;

        TestClock(Context context) {
            super(context);
            setClickable(true);
            setUseAlarmStopSlider(true);
            layout(0, 0, Utility.dpToPx(context, 400), Utility.dpToPx(context, 100));
        }

        @Override
        public void snooze() {
            snoozes++;
        }

        @Override
        public void stopAlarm() {
            stops++;
        }
    }

    private void withRingingAlarm(Runnable check) {
        assertTrue(context.getPackageName().endsWith(".alarmtests"));
        assertFalse(AlarmService.isRunning);
        AlarmService.isRunning = true;
        try {
            check.run();
        } finally {
            AlarmService.isRunning = false;
        }
    }

    private void touch(View view, int action, float x) {
        long now = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(now, now, action, x, view.getHeight() / 2f, 0);
        try {
            view.dispatchTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    @Test
    public void sliderRequiresReleaseEvenBeyondScreenEdge() {
        test.runOnMainSync(() -> withRingingAlarm(() -> {
            TestClock slider = new TestClock(context);
            float margin = Utility.dpToPx(context, 5);
            float[] ends = {-margin, slider.getWidth() + margin};
            for (float end : ends) {
                touch(slider, MotionEvent.ACTION_DOWN, slider.getWidth() / 2f);
                touch(slider, MotionEvent.ACTION_MOVE, end);
                assertTrue(slider.isInteractive());
                touch(slider, MotionEvent.ACTION_CANCEL, end);
                assertFalse(slider.isInteractive());
            }
            assertEquals(0, slider.snoozes);
            assertEquals(0, slider.stops);
            for (float end : ends) {
                touch(slider, MotionEvent.ACTION_DOWN, slider.getWidth() / 2f);
                touch(slider, MotionEvent.ACTION_MOVE, end);
                touch(slider, MotionEvent.ACTION_UP, end);
            }
            assertEquals(1, slider.snoozes);
            assertEquals(1, slider.stops);
        }));
    }

    @Test
    public void lockedNapStillReceivesCancel() {
        test.runOnMainSync(() -> {
            TestClock clock = new TestClock(context);
            clock.setUseAlarmSwipeGesture(true, Settings.ALARM_SWIPE_MODE_POWER_NAP);
            clock.draw(new Canvas());
            touch(clock, MotionEvent.ACTION_DOWN, clock.getHeight() / 5f);
            touch(clock, MotionEvent.ACTION_MOVE, clock.getWidth() / 2f);
            assertTrue(clock.isUserChangesAlarmTime());
            clock.setLocked(true);
            touch(clock, MotionEvent.ACTION_CANCEL, clock.getWidth() / 2f);
            assertFalse(clock.isInteractive());
            assertFalse(clock.isUserChangesAlarmTime());
            assertFalse(clock.isAlarmSet());
        });
    }

    @Test
    public void alarmLabelReleasesTouchWhenRingingStarts() {
        test.runOnMainSync(() -> {
            AlarmClock clock = new AlarmClock(context);
            clock.setClickable(true);
            View label = clock.getChildAt(1);
            touch(label, MotionEvent.ACTION_DOWN, 0);
            assertTrue(clock.isInteractive());
            withRingingAlarm(() -> touch(label, MotionEvent.ACTION_CANCEL, 0));
            assertFalse(clock.isInteractive());
        });
    }

    private void withClockScreen(BiConsumer<Activity, NightDreamUI> check)
            throws ReflectiveOperationException {
        assertTrue(context.getPackageName().endsWith(".alarmtests"));
        Activity activity = test.startActivitySync(new Intent(context, NightDreamActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            Field field = NightDreamActivity.class.getDeclaredField("nightDreamUI");
            field.setAccessible(true);
            NightDreamUI ui = (NightDreamUI) field.get(activity);
            test.runOnMainSync(() -> check.accept(activity, ui));
        } finally {
            test.runOnMainSync(activity::finish);
        }
    }

    @Test
    public void lockedScreenSnoozesOnlyOnDown() throws ReflectiveOperationException {
        withClockScreen((activity, ui) -> {
            BottomPanelLayout panel = activity.findViewById(R.id.bottomPanel);
            TestClock spy = new TestClock(activity);
            ui.setLocked(true);
            panel.getAlarmClock().alarmClockView = spy;
            withRingingAlarm(() -> {
                send(ui, panel, MotionEvent.ACTION_CANCEL);
                assertEquals(0, spy.snoozes);
                send(ui, panel, MotionEvent.ACTION_DOWN);
                send(ui, panel, MotionEvent.ACTION_MOVE);
                send(ui, panel, MotionEvent.ACTION_UP);
                assertEquals(1, spy.snoozes);
            });
        });
    }

    @Test
    public void cancellingClockMoveRestoresPositionAndExitsMoveMode()
            throws ReflectiveOperationException {
        withClockScreen((activity, ui) -> {
            ui.setLocked(false);
            View clock = activity.findViewById(R.id.clockLayout);
            float x = clock.getX();
            float y = clock.getY();
            try {
                Method move = NightDreamUI.class.getDeclaredMethod("enableMoveClock");
                move.setAccessible(true);
                move.invoke(ui);
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
            clock.setX(x + Utility.dpToPx(context, 10));
            clock.setY(y + Utility.dpToPx(context, 10));
            send(ui, clock, MotionEvent.ACTION_CANCEL);
            assertEquals(x, clock.getX(), 0.01f);
            assertEquals(y, clock.getY(), 0.01f);
            send(ui, clock, MotionEvent.ACTION_MOVE);
            assertEquals(x, clock.getX(), 0.01f);
            assertEquals(y, clock.getY(), 0.01f);
        });
    }

    private void send(NightDreamUI ui, View view, int action) {
        long now = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(now, now, action, 0, 0, 0);
        try {
            ui.onTouch(view, event);
        } finally {
            event.recycle();
        }
    }
}
