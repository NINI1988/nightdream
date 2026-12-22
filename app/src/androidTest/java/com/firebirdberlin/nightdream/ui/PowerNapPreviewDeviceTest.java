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

import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import androidx.test.platform.app.InstrumentationRegistry;

import com.firebirdberlin.nightdream.Settings;
import com.firebirdberlin.nightdream.Utility;

import org.junit.Test;

public class PowerNapPreviewDeviceTest {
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
            for (int y = 0; y < screenHeight - height - Utility.dpToPx(context, 4); y++) {
                for (int x = width / 4; x < 3 * width / 4; x++) {
                    if ((frame.getPixel(x, y) >>> 24) > 220) {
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
