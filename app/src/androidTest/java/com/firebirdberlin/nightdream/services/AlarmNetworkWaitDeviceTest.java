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

package com.firebirdberlin.nightdream.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.test.platform.app.InstrumentationRegistry;

import com.firebirdberlin.nightdream.Utility;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Real Handler/Looper tests; run in an isolated installation on an offline test device. */
public class AlarmNetworkWaitDeviceTest {
    private Instrumentation instrumentation;
    private Context context;

    @Before
    public void setUp() {
        instrumentation = InstrumentationRegistry.getInstrumentation();
        context = instrumentation.getTargetContext();
        assertTrue("Build with -PisolatedAlarmTests=true to protect the normal installation",
                context.getPackageName().endsWith(".alarmtests"));
        assertFalse("Use an offline test device or emulator for these tests",
                Utility.hasNetworkConnection(context));
        instrumentation.runOnMainSync(AlarmWifiService::cancelAlarmNetworkWait);
    }

    @After
    public void tearDown() {
        instrumentation.runOnMainSync(AlarmWifiService::cancelAlarmNetworkWait);
    }

    @Test
    public void cancelledWaitStopsPollingAndDoesNotRunEitherContinuation() {
        CountingContext observed = new CountingContext(context);
        AtomicInteger continuations = new AtomicInteger();
        instrumentation.runOnMainSync(() -> {
            AlarmWifiService.runWhenAlarmNetworkAvailable(observed,
                    continuations::incrementAndGet, continuations::incrementAndGet);
            assertTrue(AlarmWifiService.isWaitingForAlarmNetwork());
            AlarmWifiService.cancelAlarmNetworkWait();
            assertFalse(AlarmWifiService.isWaitingForAlarmNetwork());
        });

        SystemClock.sleep(1200L);
        instrumentation.waitForIdleSync();

        assertEquals(1, observed.checks.get());
        assertEquals(0, continuations.get());
    }

    @Test
    public void replacingWaitStopsPollingForThePreviousAttempt() {
        CountingContext previous = new CountingContext(context);
        CountingContext next = new CountingContext(context);
        AtomicInteger continuations = new AtomicInteger();
        instrumentation.runOnMainSync(() -> {
            AlarmWifiService.runWhenAlarmNetworkAvailable(previous,
                    continuations::incrementAndGet, continuations::incrementAndGet);
            AlarmWifiService.runWhenAlarmNetworkAvailable(next,
                    continuations::incrementAndGet, continuations::incrementAndGet);
        });
        SystemClock.sleep(1200L);
        instrumentation.runOnMainSync(AlarmWifiService::cancelAlarmNetworkWait);
        int checksAtCancellation = next.checks.get();
        SystemClock.sleep(700L);

        assertEquals(1, previous.checks.get());
        assertTrue(checksAtCancellation >= 2);
        assertEquals(checksAtCancellation, next.checks.get());
        assertEquals(0, continuations.get());
    }

    @Test
    public void offlineWaitTimesOutOnceOnTheMainThread() throws InterruptedException {
        CountDownLatch finished = new CountDownLatch(1);
        AtomicInteger networkReady = new AtomicInteger();
        AtomicInteger timeouts = new AtomicInteger();
        instrumentation.runOnMainSync(() -> AlarmWifiService.runWhenAlarmNetworkAvailable(
                context, networkReady::incrementAndGet, () -> {
                    assertTrue(android.os.Looper.myLooper() == android.os.Looper.getMainLooper());
                    assertFalse(AlarmWifiService.isWaitingForAlarmNetwork());
                    timeouts.incrementAndGet();
                    finished.countDown();
                }));

        assertTrue("The local-alarm continuation must be reached within 70 seconds",
                finished.await(70, TimeUnit.SECONDS));
        SystemClock.sleep(1200L);

        assertEquals(0, networkReady.get());
        assertEquals(1, timeouts.get());
    }

    private static final class CountingContext extends ContextWrapper {
        private final AtomicInteger checks = new AtomicInteger();

        CountingContext(Context context) {
            super(context);
        }

        @NonNull
        @Override
        public Context getApplicationContext() {
            return this;
        }

        @Nullable
        @Override
        public Object getSystemService(@NonNull String name) {
            if (Context.CONNECTIVITY_SERVICE.equals(name)) {
                checks.incrementAndGet();
            }
            return super.getSystemService(name);
        }
    }
}
