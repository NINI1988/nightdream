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

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.LightingColorFilter;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.AttributeSet;
import android.util.Log;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.firebirdberlin.nightdream.R;
import com.firebirdberlin.nightdream.SetAlarmClockActivity;
import com.firebirdberlin.nightdream.Settings;
import com.firebirdberlin.nightdream.Utility;
import com.firebirdberlin.nightdream.events.AppEventBus;
import com.firebirdberlin.nightdream.events.OnAlarmStarted;
import com.firebirdberlin.nightdream.events.OnAlarmStopped;
import com.firebirdberlin.nightdream.models.SimpleTime;
import com.firebirdberlin.nightdream.services.AlarmHandlerService;
import com.firebirdberlin.nightdream.services.RadioStreamService;
import com.firebirdberlin.nightdream.services.SqliteIntentService;

import java.util.Calendar;
import java.util.Locale;


public class AlarmClockView extends View {
    private static final String TAG = AlarmClockView.class.getSimpleName();
    final Handler mHandler = new Handler(Looper.getMainLooper());
    final private Handler handler = new Handler(Looper.getMainLooper());
    private final Context ctx;
    private final Paint paint = new Paint();
    private final Paint.FontMetrics previewMetrics = new Paint.FontMetrics();
    private final RectF previewBounds = new RectF();
    private final DashPathEffect previewDash = new DashPathEffect(new float[]{20f, 40f}, 0f);
    private String previewText = "";
    private final Rect alarmTimeRect = new Rect(0, 0, 0, 0);
    private HotCorner cornerLeft;
    private HotCorner cornerRight;
    public int touch_zone_radius = 150;
    public int quiet_zone_size = 60;
    SimpleTime time = null;
    GestureDetector mGestureDetector;
    GestureDetector.SimpleOnGestureListener mSimpleOnGestureListener = new LocalSimpleOnGestureListener();
    private boolean locked = false;
    private boolean FingerDown;
    private boolean userChangesAlarmTime = false;
    private boolean FingerDownDeleteAlarm = false;
    private boolean useAlarmSwipeGesture = false;
    private String alarmSwipeMode = Settings.ALARM_SWIPE_MODE_ALARM;
    public boolean useAlarmStopSlider = false;
    private boolean useSingleTap = true;
    private boolean useLongPress = false;
    private float sliderHandleX = -1;
    private boolean isSliding = false;
    private int customColor = Color.parseColor("#2196F3");
    private int paddingHorizontal = 0;
    private ColorFilter customColorFilter;
    private boolean blinkStateOn = false;
    Runnable blink = new Runnable() {
        public void run() {
            handler.removeCallbacks(blink);
            if (alarmIsRunning()) {
                blinkStateOn = !blinkStateOn;
                invalidate();
                handler.postDelayed(blink, 1000);
            } else {
                blinkStateOn = false;
                invalidate();
            }
        }
    };
    Runnable powerNapTick = new Runnable() {
        public void run() {
            handler.removeCallbacks(powerNapTick);
            if (isPowerNap() && isAlarmSet() && !alarmIsRunning()) {
                postAlarmTime();
                invalidate();
                handler.postDelayed(powerNapTick, nextNapTickDelay(time.getRemainingMillis()));
            }
        }
    };
    private Float lastMoveEventY = null;
    private int lastMinSinceDragStart = 0;
    private onAlarmChangeListener listener;
    private float lastHourX = -1;
    private int lastHour = -1;

    public AlarmClockView(Context context) {
        super(context);
        this.ctx = context;
        init();
    }

    public AlarmClockView(Context context, AttributeSet attrs) {
        super(context, attrs);
        this.ctx = context;
        init();
    }

    private final java.util.function.Consumer<Object> eventListener = event -> {
        if (event instanceof OnAlarmStarted || event instanceof OnAlarmStopped) {
            post(() -> {
                handler.removeCallbacks(blink);
                handler.removeCallbacks(powerNapTick);
                blinkStateOn = false;
                isSliding = false;
                sliderHandleX = -1;
                // The next alarm may already have arrived before the previous one stopped.
                if (event instanceof OnAlarmStarted) {
                    activateAlarmUI();
                }
                if (isPowerNap() && isAlarmSet() && !alarmIsRunning()) {
                    handler.post(powerNapTick);
                }
                postAlarmTime();
                invalidate();
                requestLayout();
            });
        }
    };

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        AppEventBus.addListener(eventListener);
        if (isPowerNap() && isAlarmSet() && !alarmIsRunning()) {
            handler.post(powerNapTick);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        handler.removeCallbacks(blink);
        handler.removeCallbacks(powerNapTick);
        AppEventBus.removeListener(eventListener);
    }

    private void init() {
        mGestureDetector = new GestureDetector(ctx, mSimpleOnGestureListener);
        cornerLeft = new HotCorner(Position.LEFT);
        cornerLeft.setIconResource(getResources(), isPowerNapMode() ? R.drawable.ic_hourglass : R.drawable.ic_alarm_clock_icon);
        cornerRight = new HotCorner(Position.RIGHT);
        cornerRight.setIconResource(getResources(), R.drawable.ic_no_alarm_clock);
        initColorFilters();
        if (isPowerNap() && isAlarmSet() && !alarmIsRunning()) {
            handler.post(powerNapTick);
        }
    }

    public void setPaddingHorizontal(int paddingHorizontal) {
        this.paddingHorizontal = paddingHorizontal;
    }

    public void setUseAlarmSwipeGesture(boolean enabled, String mode) {
        alarmSwipeMode = (mode != null) ? mode : Settings.ALARM_SWIPE_MODE_ALARM;
        useAlarmSwipeGesture = enabled || isPowerNapMode();
        if (cornerLeft != null) {
            cornerLeft.setIconResource(getResources(), isPowerNapMode() ? R.drawable.ic_hourglass : R.drawable.ic_alarm_clock_icon);
        }
        if (isPowerNap() && isAlarmSet() && !alarmIsRunning()) {
            handler.post(powerNapTick);
        } else {
            handler.removeCallbacks(powerNapTick);
        }
        if (useAlarmSwipeGesture) {
            this.setUseLongPress(true);
        }
    }

    public void setUseAlarmSwipeGesture(boolean enabled) {
        setUseAlarmSwipeGesture(enabled, Settings.ALARM_SWIPE_MODE_ALARM);
    }

    public boolean isPowerNapMode() {
        return Settings.ALARM_SWIPE_MODE_POWER_NAP.equals(alarmSwipeMode);
    }

    public boolean isPowerNap() {
        if (isPowerNapMode()) {
            return true;
        }
        if (time != null && !Utility.isEmpty(time.name)) {
            return java.util.Objects.equals(time.name, ctx.getString(R.string.power_nap));
        }
        return false;
    }

    static int calculateTimerMinutes(float x, float startX, float endX, boolean roundToFive) {
        return calculateMinutes(x, startX, endX, 1, roundToFive ? 5 : 1);
    }

    static int calculatePowerNapMinutes(float x, float startX, float endX) {
        return calculateMinutes(x, startX, endX, 5, 5);
    }

    private static int calculateMinutes(float x, float startX, float endX, int min, int step) {
        float width = Math.max(1.0f, endX - startX);
        float progress = Math.max(0.0f, Math.min(1.0f, (x - startX) / width));
        return Math.max(min, Math.round((min + progress * (60 - min)) / step) * step);
    }

    static long nextNapTickDelay(long remainingMillis) {
        if (remainingMillis <= 5 * 60000L) return 1000L;
        return (remainingMillis - 1) % 60000L + 1;
    }

    private Calendar calculatePowerNapTime(float x) {
        int w = getWidth();
        float startX = paddingHorizontal + touch_zone_radius;
        float endX = (float) w - paddingHorizontal - touch_zone_radius;
        int minutes = calculatePowerNapMinutes(x, startX, endX);

        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.MINUTE, minutes);
        previewText = String.format(Locale.US, "+%d min - %s", minutes,
                Utility.getTimeFormatted(ctx, cal));
        return cal;
    }

    public boolean isUserChangesAlarmTime() {
        return userChangesAlarmTime;
    }

    public void setUseAlarmStopSlider(boolean enabled) {
        useAlarmStopSlider = enabled;
    }

    public void setUseSingleTap(boolean useSingleTap) {
        this.useSingleTap = useSingleTap;
    }

    public void setUseLongPress(boolean useLongPress) {
        this.useLongPress = useLongPress || this.useAlarmSwipeGesture;
    }

    public void setOnAlarmChangedListener(onAlarmChangeListener listener) {
        this.listener = listener;
        postAlarmTime();
    }

    void postAlarmTime() {
        if (listener != null) {
            listener.onAlarmChanged(getAlarmTimeFormatted());
        }
    }

    public void setLocked(boolean on) {
        locked = on;
    }

    public void setCustomColor(int primary) {
        customColor = primary;
        initColorFilters();
        invalidate();
    }

    private void initColorFilters() {
        customColorFilter = new LightingColorFilter(customColor, 1);
    }

    public boolean isInteractive() {
        return (FingerDown || FingerDownDeleteAlarm || isSliding);
    }

    private float distance(Point a, Point b) {
        return (float) Math.sqrt(Math.pow(a.x - b.x, 2) + Math.pow(a.y - b.y, 2));
    }

    private Point getClickedPoint(MotionEvent e) {
        return new Point((int) e.getX(), (int) e.getY());
    }

    @Override
    public boolean onTouchEvent(@NonNull MotionEvent e) {
        int action = e.getActionMasked();
        Log.d(TAG, "onTouchEvent: " + action);

        // A lock or a ringing alarm can change the visible controls mid-gesture.
        if (action == MotionEvent.ACTION_CANCEL) {
            mGestureDetector.onTouchEvent(e);
            return resetTouchState();
        }

        // the view should be visible before the user interacts with it
        if (!isClickable() || locked) return false;

        if (useAlarmStopSlider && alarmIsRunning()) {
            return handleAlarmSliderEvents(e);
        }

        if (showRightCorner()) {
            boolean success = mGestureDetector.onTouchEvent(e) || handleAlarmCancelling(e);
            if (success) return true;
        }
        if (showLeftCorner()) {
            return mGestureDetector.onTouchEvent(e) || handleAlarmSetEvents(e);
        }
        return false;
    }

    private boolean resetTouchState() {
        boolean handled = isInteractive();
        FingerDown = false;
        FingerDownDeleteAlarm = false;
        isSliding = false;
        sliderHandleX = -1;
        userChangesAlarmTime = false;
        lastMoveEventY = null;
        if (isPowerNapMode()) {
            postAlarmTime();
        }
        invalidate();
        return handled;
    }

    private boolean handleAlarmSetEvents(MotionEvent e) {
        if (alarmIsRunning()) return false;
        float tX = e.getX();
        float tY = e.getY();

        Point click = getClickedPoint(e);
        Point ll = new Point(0, getHeight()); // lower left corner
        float dist = distance(click, ll);

        // set alarm clock
        switch (e.getAction()) {
            case MotionEvent.ACTION_DOWN:
                // Allow start only in the lower left corner
                if (dist > quiet_zone_size && cornerLeft.isInside(click)) { // left corner
                    FingerDown = true;
                    this.invalidate();
                    this.lastMoveEventY = tY;
                    this.lastMinSinceDragStart = 0;
                    return true;
                }
                return false;
            case MotionEvent.ACTION_MOVE:
                if (!FingerDown) return false;
                boolean wasChanging = userChangesAlarmTime;
                userChangesAlarmTime = dist > touch_zone_radius;
                if (isPowerNapMode()) {
                    if (userChangesAlarmTime) {
                        calculatePowerNapTime(tX);
                    }
                    if (wasChanging != userChangesAlarmTime) {
                        postAlarmTime();
                    }
                } else if (userChangesAlarmTime) {
                    cancelAlarm();
                    XYtotime(tX, tY);
                }
                this.invalidate();
                this.lastMoveEventY = tY;
                break;
            case MotionEvent.ACTION_UP:
                if (!FingerDown) return false;
                if (dist > touch_zone_radius) {
                    if (isPowerNapMode()) {
                        Calendar nap = calculatePowerNapTime(tX);
                        cancelAlarm();
                        setAlarmTime(nap.get(Calendar.HOUR_OF_DAY), nap.get(Calendar.MINUTE),
                                nap.get(Calendar.SECOND));
                    } else {
                        XYtotime(tX, tY);
                    }
                    setAlarm();
                }
                resetTouchState();
                break;
        }
        return false;
    }

    private boolean handleAlarmCancelling(MotionEvent e) {
        Point click = getClickedPoint(e);
        Point lr = new Point(getWidth(), getHeight()); // lower right corner
        float dist = distance(click, lr);
        boolean isInside = dist > quiet_zone_size && cornerRight.isInside(click);

        switch (e.getAction()) {
            case MotionEvent.ACTION_DOWN:
                if (isInside) {
                    FingerDownDeleteAlarm = true;
                    invalidate();
                    return true;
                }
                return false;
            case MotionEvent.ACTION_UP:
                FingerDownDeleteAlarm = false;
                invalidate();
                return false;
        }
        return false;
    }

    private boolean handleAlarmSliderEvents(MotionEvent e) {
        float x = e.getX();
        float w = getWidth();
        int maxSliderWidth = Utility.dpToPx(getContext(), 400);
        float actualSliderWidth = Math.min(w, maxSliderWidth);
        float sliderLeft = (w - actualSliderWidth) / 2;

        float centerX = w / 2;
        float handleRadius = touch_zone_radius / 3.0f;

        switch (e.getAction()) {
            case MotionEvent.ACTION_DOWN:
                if (x >= sliderLeft && x <= sliderLeft + actualSliderWidth && Math.abs(x - centerX) < handleRadius * 3) {
                    isSliding = true;
                    sliderHandleX = x;
                    invalidate();
                    return true;
                }
                break;
            case MotionEvent.ACTION_MOVE:
                if (isSliding) {
                    sliderHandleX = Math.max(sliderLeft, Math.min(x, sliderLeft + actualSliderWidth));
                    invalidate();
                    return true;
                }
                break;
            case MotionEvent.ACTION_UP:
                if (isSliding) {
                    float totalSwipe = sliderHandleX - centerX;
                    float threshold = actualSliderWidth / 4;
                    if (totalSwipe < -threshold) {
                        snooze();
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    } else if (totalSwipe > threshold) {
                        stopAlarm();
                        postAlarmTime();
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    }
                    isSliding = false;
                    sliderHandleX = -1;
                    invalidate();
                    return true;
                }
                break;
        }
        return false;
    }

    // The guide separates horizontal hour selection from vertical minute selection.
    private int previewLineY() {
        return getHeight() - 2 * touch_zone_radius;
    }

    private int heightAboveGuide() {
        return getRootView().getHeight() - getHeight() + previewLineY();
    }

    private void XYtotime(float touchX, float touchY) {
        int w = getWidth() - 2 * touch_zone_radius;
        int minuteRange = Math.max(1, heightAboveGuide());
        final boolean movingDown = lastMoveEventY != null && touchY > lastMoveEventY;
        float x = Math.max(0.0f, touchX - touch_zone_radius);
        float aboveLine = previewLineY() - touchY;

        // adjust time in 5-minute intervals when dragging upwards, and 1-minute interval when dragging downwards.
        int roundTo = (movingDown) ? 1 : 5;
        if (aboveLine > 0) {
            lastHour = (int) (lastHourX / w * 24);
            int diffVal = to_range((int) ((x - lastHourX) / w * 8), -1, 1);
            lastHour = lastHour + diffVal;
            lastHour = (lastHour >= 24) ? 23 : lastHour;
        } else {
            lastHourX = x;
            int hours = (int) (x / w * 24);
            lastHour = (hours >= 24) ? 23 : hours;
        }
        int rawMins = (int) (aboveLine / minuteRange * 60) / roundTo * roundTo;
        int resultMins = movingDown ? Math.min(rawMins, lastMinSinceDragStart)
                              : Math.max(rawMins, lastMinSinceDragStart);
        lastMinSinceDragStart = resultMins; //save mins, but without going back from value 60 to 0
        int finalMins = to_range(resultMins, 0, 59);
        setAlarmTime(lastHour, finalMins, 0);
    }

    private int to_range(int value, int min, int max) {
        return Math.max(Math.min(value, max), min);
    }

    private void setAlarmTime(int hour, int min, int second) {
        if (time == null) {
            time = new SimpleTime();
        }
        time.hour = hour;
        time.min = min;
        time.second = second;
        time.soundUri = Settings.getDefaultAlarmTone(ctx);
        time.radioStationIndex = Settings.getDefaultRadioStation(ctx);
        previewText = Utility.getTimeFormatted(ctx, time.getCalendar());
        postAlarmTime();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        if (!isClickable()) return;

        paint.setFlags(Paint.ANTI_ALIAS_FLAG);
        paint.setColorFilter(customColorFilter);

        int w = getWidth();
        int viewHeight = getHeight();
        int hotCornerHeight = Utility.dpToPx(getContext(), 60);

        // touch zones
        touch_zone_radius = Math.min(w, hotCornerHeight);
        quiet_zone_size = touch_zone_radius / 4;

        if (useAlarmStopSlider && alarmIsRunning()) {
            drawSlider(canvas, w, hotCornerHeight, viewHeight);
        } else {
            if (showLeftCorner()) {
                cornerLeft.setCenter(paddingHorizontal, viewHeight);
                cornerLeft.setRadius(touch_zone_radius);
                cornerLeft.setActive(FingerDown);
                cornerLeft.draw(canvas, paint);

            }
            if (showRightCorner()) {
                cornerRight.setCenter(w - paddingHorizontal, viewHeight);
                cornerRight.setRadius(touch_zone_radius);
                cornerRight.setIconResource(
                        getResources(),
                        alarmIsRunning() ? R.drawable.ic_no_audio : R.drawable.ic_no_alarm_clock
                );
                cornerRight.setActive(FingerDownDeleteAlarm || blinkStateOn);
                cornerRight.draw(canvas, paint);
            }
        }

        if (userChangesAlarmTime) {
            drawTimePreview(canvas, w);
        }
    }

    private void drawTimePreview(@NonNull Canvas canvas, int width) {
        int lineY = previewLineY();
        float padding = Utility.dpToPx(ctx, 10);
        float availableWidth = width - 6 * padding;
        float availableHeight = heightAboveGuide() - 4 * padding;
        if (availableWidth <= 0 || availableHeight <= 0) return;

        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(isPowerNapMode()
                ? getResources().getDimension(R.dimen.power_nap_slider_text_size)
                : Utility.dpToPx(ctx, 24));
        paint.getFontMetrics(previewMetrics);
        float scale = Math.min(availableWidth / paint.measureText(previewText),
                availableHeight / (previewMetrics.descent - previewMetrics.ascent));
        if (scale < 1f) {
            paint.setTextSize(paint.getTextSize() * scale);
            paint.getFontMetrics(previewMetrics);
        }

        float centerX = width / 2f;
        float halfWidth = paint.measureText(previewText) / 2f + 2 * padding;
        float baseline = lineY - previewMetrics.descent - 2 * padding;
        previewBounds.set(centerX - halfWidth, baseline + previewMetrics.ascent - padding,
                centerX + halfWidth, baseline + previewMetrics.descent + padding);
        float radius = previewBounds.height() / 2f;

        paint.setColor(Color.WHITE);
        paint.setStrokeWidth(6f);
        paint.setPathEffect(previewDash);
        canvas.drawLine(0, lineY, width, lineY, paint);
        paint.setPathEffect(null);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x99000000);
        canvas.drawRoundRect(previewBounds, radius, radius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2f);
        paint.setColor(Color.WHITE);
        paint.setAlpha(50);
        canvas.drawRoundRect(previewBounds, radius, radius, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(255);
        paint.setShadowLayer(8f, 2f, 2f, Color.BLACK);
        canvas.drawText(previewText, centerX, baseline, paint);
        paint.clearShadowLayer();
    }

    private void drawSlider(Canvas canvas, int w, int sliderHeight, int viewHeight) {
        int maxSliderWidth = Utility.dpToPx(getContext(), 400);
        float actualSliderWidth = Math.min(w, maxSliderWidth);
        float sliderLeft = (w - actualSliderWidth) / 2;

        float handleRadius = sliderHeight * 0.8f / 2.0f;
        float centerY = viewHeight - (sliderHeight / 2.0f);
        float centerX = w / 2.0f;

        // Draw Engraved Pill Background
        RectF pillRect = new RectF(sliderLeft + 10, centerY - handleRadius, sliderLeft + actualSliderWidth - 10, centerY + handleRadius);

        // Dark inner fill with semi-transparent dark rounded pill background (#99000000)
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.parseColor("#99000000"));
        canvas.drawRoundRect(pillRect, handleRadius, handleRadius, paint);

        // Engraved effect (subtle top shadow and bottom highlight)
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.0f);

        // Bottom highlight (white)
        paint.setColor(Color.WHITE);
        paint.setAlpha(50);
        canvas.drawRoundRect(pillRect, handleRadius, handleRadius, paint);

        // Top shadow (black)
        canvas.save();
        canvas.clipRect(pillRect.left, pillRect.top, pillRect.right, centerY);
        paint.setColor(Color.BLACK);
        paint.setAlpha(45);
        canvas.drawRoundRect(pillRect, handleRadius, handleRadius, paint);
        canvas.restore();

        // Draw labels with soft text drop-shadow
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(255);
        paint.setTextSize(sliderHeight / 3.2f);
        paint.setTextAlign(Paint.Align.LEFT);
        float labelY = centerY + (paint.getTextSize() / 3.0f); // Center vertically
        float trackPadding = sliderLeft + handleRadius + 20;

        paint.setColor(Color.WHITE);
        paint.setShadowLayer(8f, 2f, 2f, Color.BLACK);
        canvas.drawText(ctx.getString(R.string.action_snooze), trackPadding, labelY, paint);
        paint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(ctx.getString(R.string.action_stop), sliderLeft + actualSliderWidth - handleRadius - 20, labelY, paint);
        paint.clearShadowLayer();

        // Draw Handle
        float handleX = isSliding ? sliderHandleX : centerX;
        float clampedHandleX = Math.max(sliderLeft + handleRadius + 10, Math.min(handleX, sliderLeft + actualSliderWidth - handleRadius - 10));

        paint.setColor(customColor);
        paint.setAlpha(blinkStateOn ? 255 : 200);
        canvas.drawCircle(clampedHandleX, centerY, handleRadius - 4, paint);
        paint.setColorFilter(null);
    }

    boolean hasVisibleContent() {
        return alarmIsRunning() || showAlarmTime() || showLeftCorner() || showRightCorner();
    }

    private boolean showAlarmTime() {
        return (isAlarmSet() || userChangesAlarmTime);
    }

    private boolean showLeftCorner() {
        if (locked || !useAlarmSwipeGesture) {
            return FingerDown;
        }
        if (FingerDown) {
            return true;
        }
        if (isPowerNapMode()) {
            return !hasUpcomingAlarmInNext60Minutes();
        } else {
            return !isAlarmSet();
        }
    }

    private boolean hasUpcomingAlarmInNext60Minutes() {
        if (alarmIsRunning()) {
            return true;
        }
        if (time == null || !time.isActive) {
            return false;
        }
        Calendar alarmTime = time.getCalendar();
        if (alarmTime == null) {
            return false;
        }
        long now = System.currentTimeMillis();
        long alarmMs = alarmTime.getTimeInMillis();
        long diffMs = alarmMs - now;
        return diffMs >= 0 && diffMs <= 60 * 60 * 1000L;
    }

    private boolean showRightCorner() {
        if (locked) return false;
        if (!useSingleTap && !useLongPress) return false;
        if (alarmIsRunning()) return !useAlarmStopSlider;
        if (userChangesAlarmTime) return !isPowerNapMode();
        return isAlarmSet() && !time.isRecurring();

    }

    public String getAlarmTimeFormatted() {
        if (alarmIsRunning()) {
            SimpleTime current = AlarmHandlerService.getCurrentlyActiveAlarm();
            if (current != null) {
                if (Utility.isEmpty(current.name)) {
                    Calendar cal = current.getTodaysAlarmTIme();
                    if (cal != null) {
                        return Utility.getTimeFormatted(ctx, cal);
                    }
                } else {
                    return current.name;
                }
            }
        }
        if ((userChangesAlarmTime || isAlarmSet()) && time != null) {
            if (isPowerNap() && !userChangesAlarmTime) {
                final long remainingMs = Math.max(0L, time.getRemainingMillis());
                if (remainingMs <= 60 * 60 * 1000L) {
                    long totalSeconds = remainingMs / 1000;
                    long totalMinutes = (remainingMs + 59999) / 60000;
                    long minutes = (totalSeconds % 3600) / 60;
                    long seconds = totalSeconds % 60;

                    if (remainingMs < 5 * 60 * 1000L) {
                        return String.format(Locale.US, "%02d:%02d", minutes, seconds);
                    } else {
                        return String.format(Locale.US, "%d min", totalMinutes);
                    }
                }
            }
            return Utility.getTimeFormatted(ctx, time.getCalendar());
        }
        return "";
    }

    private boolean alarmIsRunning() {
        return AlarmHandlerService.alarmIsRunning();
    }

    public void activateAlarmUI() {
        if (locked) {
            return;
        }
        handler.removeCallbacks(blink);
        if (alarmIsRunning()) {
            handler.postDelayed(blink, 1000);
        }
    }

    public boolean isAlarmSet() {
        return (this.time != null);
    }

    public void stopAlarm() {
        Log.d(TAG, "stopAlarm()");
        handler.removeCallbacks(blink);
        handler.removeCallbacks(powerNapTick);
        this.blinkStateOn = false;
        this.isSliding = false;
        this.sliderHandleX = -1;
        if (!alarmIsRunning()) {
            SqliteIntentService.deleteAlarm(ctx, time);
        }
        time = null;

        if (RadioStreamService.streamingMode == RadioStreamService.StreamingMode.ALARM) {
            Settings settings = new Settings(ctx);
            AlarmHandlerService.stop(ctx, settings.keepRadioStreamRunning);
        } else {
            AlarmHandlerService.stop(ctx);
        }

        postAlarmTime();
        invalidate();
        requestLayout();
    }

    public void snooze() {
        handler.removeCallbacks(blink);
        this.blinkStateOn = false;
        AlarmHandlerService.snooze(ctx);
        toast("S N O O Z E");
    }

    private void setAlarm() {
        handler.removeCallbacks(blink);
        handler.removeCallbacks(powerNapTick);
        this.blinkStateOn = false;
        time.isActive = true;
        if (isPowerNapMode()) {
            time.name = getResources().getString(R.string.power_nap);
            handler.post(powerNapTick);
        } else {
            time.name = getResources().getString(R.string.alarm);
        }
        AlarmHandlerService.set(ctx, time);
    }

    public void cancelAlarm() {
        Log.d(TAG, "cancelAlarm()");
        handler.removeCallbacks(powerNapTick);
        if (isAlarmSet()) {
            AlarmHandlerService.cancel(ctx);
        }

        this.time = null;
    }

    protected void updateTime(SimpleTime time) {
        this.time = time;
        handler.removeCallbacks(powerNapTick);
        if (isPowerNap() && isAlarmSet() && !alarmIsRunning()) {
            handler.post(powerNapTick);
        }
        post(() -> {
            postAlarmTime();
            invalidate();
            if (time == null) {
                Log.w(TAG, "no next alarm");
            } else {
                Log.w(TAG, String.format("next Alarm %02d:%02d", time.hour, time.min));
            }
            requestLayout();
        });
    }

    @SuppressWarnings("deprecation")
    void toast(final CharSequence text) {
        mHandler.post(new Runnable() {
            @Override
            public void run() {
                PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.FULL_WAKE_LOCK
                        | PowerManager.ACQUIRE_CAUSES_WAKEUP, "nightdream:toastTag");
                wl.acquire(15000);
                Toast.makeText(ctx, text, Toast.LENGTH_LONG).show();
            }
        });
    }

    private enum Position {LEFT, RIGHT}

    public interface onAlarmChangeListener {
        void onAlarmChanged(String alarmString);
    }

    class LocalSimpleOnGestureListener extends GestureDetector.SimpleOnGestureListener {

        @Override
        public boolean onSingleTapConfirmed(MotionEvent e) {
            super.onSingleTapConfirmed(e);
            Point click = getClickedPoint(e);
            if ((showAlarmTime() && alarmTimeRect.contains(click.x, click.y)) ||
                    (showLeftCorner() && cornerLeft.isInside(click))) {
                SetAlarmClockActivity.start(getContext());
                return true;
            }

            if (showRightCorner() && cornerRight.isInside(click)) {
                if (useSingleTap) {
                    stopAlarm();
                    postAlarmTime();
                } else if (useLongPress) {
                    String msg = getResources().getString(R.string.message_stop_alarm_long_press);
                    toast(msg);
                }
                return true;
            }
            return false;
        }

        @Override
        public void onLongPress(MotionEvent e) {
            super.onLongPress(e);
            Point click = getClickedPoint(e);
            if (useLongPress && showRightCorner() && cornerRight.isInside(click)) {
                stopAlarm();
                postAlarmTime();
            }
        }
    }

    class HotCorner {
        Point center;
        int radius;
        int radius2;
        int radius3;
        int radius4;
        boolean activated = false;
        Bitmap icon;
        Bitmap scaledIcon;
        Position position;
        ColorFilter colorFilter = new PorterDuffColorFilter(Color.BLACK, PorterDuff.Mode.SRC_ATOP);

        HotCorner(Position position) {
            this.center = new Point();
            this.setRadius(100);
            this.position = position;
        }

        void setActive(boolean activated) {
            this.activated = activated;
        }

        public void setCenter(Point center) {
            this.center = center;
        }

        void setCenter(int x, int y) {
            this.center.x = x;
            this.center.y = y;
        }


        void setRadius(int radius) {
            final int r = Math.max(100, radius);
            if (r == this.radius) return;

            this.radius = r;
            this.radius2 = (int) (0.93 * r);
            this.radius3 = (int) (0.86 * r);
            this.radius4 = (int) (0.6 * r);
            if (this.icon != null) {
                this.scaledIcon = Bitmap.createScaledBitmap(this.icon, radius4, radius4, false);
            }
        }

        boolean isInside(Point p) {
            int dist = (int) distance(p, center);
            return (dist < this.radius);
        }

        void setIconResource(Resources res, int iconID) {
            Drawable drawable = androidx.core.content.res.ResourcesCompat.getDrawable(res, iconID, null);
            if (drawable != null) {
                final int w = (drawable.getIntrinsicWidth() <= 0) ? 96 : drawable.getIntrinsicWidth();
                final int h = (drawable.getIntrinsicHeight() <= 0) ? 96 : drawable.getIntrinsicHeight();
                this.icon = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(this.icon);
                drawable.setBounds(0, 0, canvas.getWidth(), canvas.getHeight());
                drawable.draw(canvas);
            } else {
                this.icon = BitmapFactory.decodeResource(res, iconID);
            }
            if (this.icon != null) {
                this.scaledIcon = Bitmap.createScaledBitmap(this.icon, radius4, radius4, false);
            }
        }

        private void drawLayer(Canvas canvas, Paint paint, int size) {
            // Extend the other three corners offscreen so each layer has a continuous fill.
            boolean left = position == Position.LEFT;
            float x1 = left ? -size : center.x - size;
            float x2 = left ? center.x + size : getWidth() + size;
            float verticalRadius = size - (radius - size) / 2f;
            canvas.drawRoundRect(x1, center.y - size, x2, center.y + size,
                    size, verticalRadius, paint);
        }

        void draw(Canvas canvas, Paint paint) {
            paint.setColor(Color.WHITE);
            paint.setAlpha(activated ? 255 : 153);
            drawLayer(canvas, paint, radius);

            paint.setColor(Color.BLACK);
            drawLayer(canvas, paint, radius2);

            paint.setColor(Color.WHITE);
            paint.setAlpha(activated ? 153 : 102);
            drawLayer(canvas, paint, radius3);

            ColorFilter filter = paint.getColorFilter();
            paint.setColorFilter(colorFilter);
            if (position == Position.LEFT) {
                canvas.drawBitmap(scaledIcon, center.x + 5, center.y - radius4 - 5, paint);
            } else {
                canvas.drawBitmap(scaledIcon, center.x - radius4 - 5, center.y - radius4 - 5, paint);
            }
            paint.setColorFilter(filter);
        }
    }
}
