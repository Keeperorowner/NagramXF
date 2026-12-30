package org.telegram.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.telegram.ui.CanaryRegressionTest.activity;
import static org.telegram.ui.CanaryRegressionTest.onUi;

import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.exteragram.messenger.pillstack.ui.PillStackView;
import com.exteragram.messenger.pillstack.ui.pills.BasePill;

import org.junit.Test;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.AvatarCornerHelper;

public final class PillPortTest {
    private static int nextId = Integer.MIN_VALUE;

    /** Capture the view's timer without waiting for wall time or starting a data source. */
    private static class Probe extends BasePill {
        final int id = nextId++;
        int updates, forced;
        Runnable timer;
        long delay;

        Probe() { super(activity, null); }
        @Override public int getPillId() { return id; }
        @Override public long getRefreshInterval() { return 60_000L; }
        @Override public void onPillClicked() {}
        @Override public boolean onPillLongClicked() { return false; }
        @Override public void updateColors() {}
        @Override public void onUpdateData(boolean force) {
            updates++;
            if (force) forced++;
        }

        void complete() { markDataUpdated(); }

        @Override public boolean postDelayed(Runnable action, long delayMillis) {
            assertNull("only one timer per pill", timer);
            timer = action;
            delay = delayMillis;
            return true;
        }

        @Override public boolean removeCallbacks(Runnable action) {
            if (timer != action) return super.removeCallbacks(action);
            timer = null;
            return true;
        }
    }

    @Test
    public void stackVisibilityPausesAllTimersButSelectionDoesNot() throws Exception {
        onUi(() -> {
            PillStackView stack = new PillStackView(activity);
            stack.setVisibilityFactor(0f);
            Probe first = new Probe(), second = new Probe();
            stack.addPill(first);
            activity.addContentView(stack, new FrameLayout.LayoutParams(1, 1));
            try {
                stack.addPill(second);
                assertTrue(second.isAttachedToWindow());
                assertEquals(0, first.updates + second.updates);
                assertNull(first.timer);
                assertNull(second.timer);

                stack.setVisibilityFactor(1f);
                assertEquals(View.GONE, second.getVisibility());
                assertEquals(1, first.updates);
                assertEquals(1, second.updates);
                stack.setCurrentIndex(1);
                assertNotNull(first.timer);
                assertNotNull(second.timer);
                Runnable stale = first.timer;
                stack.onVisibilityAggregated(false);
                assertNull(first.timer);
                assertNull(second.timer);
                stale.run();
                first.complete();
                assertNull(first.timer);

                stack.onVisibilityAggregated(true);
                stack.onVisibilityAggregated(true);
                assertEquals("fresh", 1, first.updates);
                assertEquals("due", 2, second.updates);
                assertNotNull(first.timer);
                assertTrue(first.delay > 0 && first.delay <= first.getRefreshInterval());
                assertNotNull(second.timer);
                stack.setVisibilityFactor(0f);
                assertNull(first.timer);
                assertNull(second.timer);
            } finally {
                ((ViewGroup) stack.getParent()).removeView(stack);
            }
            return null;
        });
    }

    @Test
    public void pendingRefreshRunsOnceAndLateCompletionCannotRearmRemovedPill() throws Exception {
        onUi(() -> {
            PillStackView stack = new PillStackView(activity);
            Probe pending = new Probe() {
                boolean force = true;
                @Override protected boolean shouldForceRefresh() {
                    boolean result = force;
                    force = false;
                    return result;
                }
            };
            Probe manual = new Probe() {
                @Override public long getRefreshInterval() { return 0; }
            };
            pending.complete();
            assertNull(pending.timer);
            stack.addPill(pending);
            stack.addPill(manual);
            activity.addContentView(stack, new FrameLayout.LayoutParams(1, 1));
            try {
                assertEquals(1, pending.updates);
                assertEquals(1, pending.forced);
                assertNotNull(pending.timer);
                pending.timer.run();
                assertEquals(2, pending.updates);
                assertEquals(1, pending.forced);
                assertEquals(0, manual.updates);
                assertNull(manual.timer);
                Runnable stale = pending.timer;
                stack.clearPills();
                assertFalse(pending.isAttachedToWindow());
                assertNull(pending.timer);
                stale.run();
                pending.complete();
                assertEquals(2, pending.updates);
                assertNull(pending.timer);
            } finally {
                ((ViewGroup) stack.getParent()).removeView(stack);
            }
            return null;
        });
    }

    @Test
    public void storyCompensationKeepsPositiveRadiiAndClampsSmallCorners() {
        for (int corners = 0; corners <= 3; corners++) {
            assertEquals(0, AvatarCornerHelper.getAvatarRoundRadius(46, corners, false, true, false));
            assertEquals(0, AvatarCornerHelper.getAvatarRoundRadius(46, corners, true, true, false));
        }
        int compensated = AndroidUtilities.dp(20.5f);
        assertEquals(AndroidUtilities.dp(23), AvatarCornerHelper.getAvatarRoundRadius(46, 28, false, false, false));
        assertEquals(compensated, AvatarCornerHelper.getAvatarRoundRadius(46, 28, false, true, false));
        assertEquals((compensated * 42) >> 6, AvatarCornerHelper.getAvatarRoundRadius(46, 28, true, true, false));
        assertEquals(compensated, AvatarCornerHelper.getAvatarRoundRadius(46, 28, true, true, true));
    }
}
