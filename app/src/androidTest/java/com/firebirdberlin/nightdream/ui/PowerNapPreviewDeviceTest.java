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
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import androidx.test.platform.app.InstrumentationRegistry;

import com.firebirdberlin.nightdream.NightDreamActivity;
import com.firebirdberlin.nightdream.Settings;
import com.firebirdberlin.nightdream.Utility;
import com.firebirdberlin.nightdream.models.SimpleTime;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class PowerNapPreviewDeviceTest {
    @Test
    public void panelRefreshKeepsNapGestureAndReleaseRestartsTimeout() {
        Instrumentation test = InstrumentationRegistry.getInstrumentation();
        Context context = test.getTargetContext();
        assertTrue(context.getPackageName().endsWith(".alarmtests"));
        Activity activity = test.startActivitySync(new Intent(context, NightDreamActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            test.runOnMainSync(() -> {
                BottomPanelLayout panel = new BottomPanelLayout(activity);
                panel.setUseAlarmSwipeGesture(true, Settings.ALARM_SWIPE_MODE_POWER_NAP);
                panel.setActivePanel(BottomPanelLayout.Panel.ALARM_CLOCK);
                AlarmClock clock = panel.getAlarmClock();
                clock.updateTime(null);
                List<Boolean> interactions = new ArrayList<>();
                panel.setUserInteractionObserver(() -> interactions.add(clock.isInteractive()));
                int width = Utility.dpToPx(context, 640);
                int height = Utility.dpToPx(context, 120);
                panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
                panel.layout(0, 0, width, height);
                Bitmap frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                panel.draw(new Canvas(frame));
                frame.recycle();
                float start = height / 5f;
                float y = height * 0.8f;
                long now = SystemClock.uptimeMillis();
                swipeEvent(panel, now, MotionEvent.ACTION_DOWN, start, y);
                swipeEvent(panel, now, MotionEvent.ACTION_MOVE, width / 2f, y);
                assertTrue(clock.isInteractive());
                panel.setup();
                panel.setup();
                assertTrue(clock.alarmClockView.isUserChangesAlarmTime());
                swipeEvent(panel, now, MotionEvent.ACTION_UP, start, y);
                assertFalse(clock.isInteractive());
                assertFalse(clock.alarmClockView.isAlarmSet());
                assertEquals(Arrays.asList(true, false), interactions);
                now = SystemClock.uptimeMillis();
                swipeEvent(panel, now, MotionEvent.ACTION_DOWN, start, y);
                swipeEvent(panel, now, MotionEvent.ACTION_MOVE, width / 2f, y);
                swipeEvent(panel, now, MotionEvent.ACTION_CANCEL, width / 2f, y);
                assertFalse(clock.isInteractive());
                assertFalse(clock.alarmClockView.isAlarmSet());
                assertEquals(Arrays.asList(true, false, true, false), interactions);
            });
        } finally {
            test.runOnMainSync(activity::finish);
        }
    }

    @Test
    public void cancelledRightCornerReleasesInteraction() {
        Instrumentation test = InstrumentationRegistry.getInstrumentation();
        Context context = test.getTargetContext();
        assertTrue(context.getPackageName().endsWith(".alarmtests"));
        test.runOnMainSync(() -> {
            AlarmClockView view = new AlarmClockView(context);
            view.setClickable(true);
            SimpleTime existing = new SimpleTime(System.currentTimeMillis() + 7200000L);
            existing.isActive = true;
            view.updateTime(existing);
            int width = Utility.dpToPx(context, 640);
            int height = Utility.dpToPx(context, 120);
            view.layout(0, 0, width, height);
            Bitmap frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            view.draw(new Canvas(frame));
            frame.recycle();
            float x = width - height / 5f;
            float y = height * 0.8f;
            long now = SystemClock.uptimeMillis();
            swipeEvent(view, now, MotionEvent.ACTION_DOWN, x, y);
            assertTrue(view.isInteractive());
            swipeEvent(view, now, MotionEvent.ACTION_CANCEL, x, y);
            assertFalse(view.isInteractive());
            assertSame(existing, view.time);
        });
    }

    @Test
    public void returningToStartClearsNapOnRelease() {
        Instrumentation test = InstrumentationRegistry.getInstrumentation();
        Context context = test.getTargetContext();
        assertTrue(context.getPackageName().endsWith(".alarmtests"));
        test.runOnMainSync(() -> {
            AlarmClockView view = new AlarmClockView(context);
            view.setClickable(true);
            view.setUseAlarmSwipeGesture(true, Settings.ALARM_SWIPE_MODE_POWER_NAP);
            int width = Utility.dpToPx(context, 640);
            int height = Utility.dpToPx(context, 120);
            view.layout(0, 0, width, height);
            Bitmap frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(frame);
            view.draw(canvas);
            int right = width - height / 5;
            int bottom = height * 4 / 5;
            StringBuilder label = new StringBuilder();
            view.setOnAlarmChangedListener(value -> {
                label.setLength(0);
                label.append(value);
            });
            long now = SystemClock.uptimeMillis();
            float start = height / 5f;
            float y = height * 0.8f;
            swipeEvent(view, now, MotionEvent.ACTION_DOWN, start, y);
            swipeEvent(view, now, MotionEvent.ACTION_MOVE, width / 2f, y);
            assertTrue(view.isUserChangesAlarmTime());
            view.draw(canvas);
            assertEquals(Color.TRANSPARENT, frame.getPixel(right, bottom));
            swipeEvent(view, now, MotionEvent.ACTION_MOVE, start, y);
            swipeEvent(view, now, MotionEvent.ACTION_UP, start, y);
            assertFalse(view.isAlarmSet());
            assertEquals("", label.toString());

            long twoHours = 2 * 60 * 60 * 1000L;
            SimpleTime existing = new SimpleTime(System.currentTimeMillis() + twoHours);
            existing.isActive = true;
            view.updateTime(existing);
            view.postAlarmTime();
            String original = label.toString();
            assertFalse(original.isEmpty());
            view.draw(canvas);
            assertTrue(Color.alpha(frame.getPixel(right, bottom)) > 0);
            frame.eraseColor(Color.TRANSPARENT);
            now = SystemClock.uptimeMillis();
            swipeEvent(view, now, MotionEvent.ACTION_DOWN, start, y);
            swipeEvent(view, now, MotionEvent.ACTION_MOVE, width / 2f, y);
            assertTrue(view.isUserChangesAlarmTime());
            view.draw(canvas);
            assertEquals(Color.TRANSPARENT, frame.getPixel(right, bottom));
            swipeEvent(view, now, MotionEvent.ACTION_UP, start, y);
            assertSame(existing, view.time);
            assertEquals(original, label.toString());
            view.draw(canvas);
            assertTrue(Color.alpha(frame.getPixel(right, bottom)) > 0);
            frame.recycle();
        });
    }

    private void swipeEvent(View view, long downTime, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(
                downTime, SystemClock.uptimeMillis(), action, x, y, 0);
        try {
            view.dispatchTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    @Test
    public void previewFitsAbovePanelWhileDragging() {
        Instrumentation test = InstrumentationRegistry.getInstrumentation();
        Context context = test.getTargetContext();
        assertTrue(context.getPackageName().endsWith(".alarmtests"));
        test.runOnMainSync(() -> {
            checkPreview(context, 640, Settings.ALARM_SWIPE_MODE_POWER_NAP);
            checkPreview(context, 360, Settings.ALARM_SWIPE_MODE_POWER_NAP);
            checkPreview(context, 640, Settings.ALARM_SWIPE_MODE_ALARM);
            checkPreview(context, 360, Settings.ALARM_SWIPE_MODE_ALARM);
        });
    }

    private void checkPreview(Context context, int widthDp, String mode) {
        int width = Utility.dpToPx(context, widthDp);
        int height = Utility.dpToPx(context, 120);
        AlarmClockView view = new AlarmClockView(context);
        view.setClickable(true);
        view.setUseAlarmSwipeGesture(true, mode);
        int screenHeight = Utility.dpToPx(context, 360);
        FrameLayout root = new FrameLayout(context);
        root.setClipChildren(false);
        root.addView(view, new FrameLayout.LayoutParams(width, height, Gravity.BOTTOM));
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(screenHeight, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, width, screenHeight);
        Bitmap frame = Bitmap.createBitmap(width, screenHeight, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(frame);
        root.draw(canvas);
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN,
                height / 5f, height * 0.8f, 0);
        MotionEvent move = MotionEvent.obtain(now, now + 100, MotionEvent.ACTION_MOVE,
                width / 2f, height * 0.8f, 0);
        try {
            // Never send ACTION_UP, which would save an alarm.
            view.onTouchEvent(down);
            view.onTouchEvent(move);
            root.draw(canvas);
            int first = screenHeight;
            int last = -1;
            int[] row = new int[width / 2];
            for (int y = 0; y < screenHeight - height - Utility.dpToPx(context, 4); y++) {
                frame.getPixels(row, 0, row.length, width / 4, y, row.length, 1);
                for (int pixel : row) {
                    if ((pixel >>> 24) > 220) {
                        first = Math.min(first, y);
                        last = Math.max(last, y);
                        break;
                    }
                }
            }
            assertTrue("Preview missing or clipped", first > 0
                    && last < screenHeight - height - Utility.dpToPx(context, 8)
                    && last - first > Utility.dpToPx(context, 10));
        } finally {
            down.recycle();
            move.recycle();
            frame.recycle();
        }
    }
}
