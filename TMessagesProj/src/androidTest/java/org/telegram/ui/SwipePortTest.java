package org.telegram.ui;

import static com.exteragram.messenger.utils.chats.SwipeAction.COPY;
import static com.exteragram.messenger.utils.chats.SwipeAction.READ_MESSAGE;
import static com.exteragram.messenger.utils.chats.SwipeAction.REPLY;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.ui.CanaryRegressionTest.instrumentation;

import android.view.View;

import com.exteragram.messenger.utils.chats.SwipeAction;
import com.exteragram.messenger.utils.chats.SwipeActionsHelper;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import tw.nekomimi.nekogram.NekoConfig;
import tw.nekomimi.nekogram.config.ConfigItem;
import xyz.nextalone.nagram.NaConfig;

public final class SwipePortTest {
    private static final List<SwipeAction> ACTIONS = Arrays.asList(REPLY, COPY, READ_MESSAGE);

    private static void withHelper(Consumer<SwipeActionsHelper> test) throws Exception {
        CanaryRegressionTest.onUi(() -> {
            View parent = new View(CanaryRegressionTest.activity);
            parent.layout(0, 0, dp(360), dp(512));
            SwipeActionsHelper helper = new SwipeActionsHelper(parent, null);
            ConfigItem loop = NaConfig.INSTANCE.getSwipeActionsLoop();
            ConfigItem reversed = NaConfig.INSTANCE.getSwipeActionsReversed();
            ConfigItem silent = NekoConfig.disableVibration;
            boolean oldLoop = loop.Bool(), oldReversed = reversed.Bool(), oldSilent = silent.Bool();
            try {
                loop.changed(false);
                reversed.changed(false);
                silent.changed(true);
                test.accept(helper);
            } finally {
                loop.changed(oldLoop);
                reversed.changed(oldReversed);
                silent.changed(oldSilent);
                helper.detach();
            }
            return null;
        });
    }

    private static void drag(SwipeActionsHelper helper, int y) {
        helper.update(-dp(50), dp(260), y);
    }

    @Test
    public void diagonalDriftDoesNotSelectAndFastVerticalSamplesMoveOneAction() throws Exception {
        withHelper(helper -> {
            int start = dp(100);
            helper.start(ACTIONS, start);
            drag(helper, start);
            for (int i = 1; i <= 12; i++) {
                helper.update(-Math.min(dp(80), dp(50 + i * 12)), dp(260) - dp(i * 12), start + dp(i * 6));
                assertSame(REPLY, helper.getSelected());
            }
            helper.start(ACTIONS, start);
            drag(helper, start);
            for (int i = 1; i <= 8; i++) {
                helper.update(-Math.min(dp(80), dp(50 + i * 8)), dp(260) - i * dp(8), start + i * dp(10));
                assertSame(REPLY, helper.getSelected());
            }
            int x = dp(260) - 8 * dp(8), turn = start + 8 * dp(10) + dp(80);
            helper.update(-dp(80), x, turn);
            assertSame(REPLY, helper.getSelected());
            helper.update(-dp(80), x, turn + dp(44));
            assertSame(COPY, helper.getSelected());
            for (int distance : new int[]{52, 82, 220}) {
                helper.start(ACTIONS, start);
                drag(helper, start);
                drag(helper, start + dp(5));
                drag(helper, start + dp(distance));
                assertSame(COPY, helper.getSelected());
                drag(helper, start + dp(distance));
                assertSame(COPY, helper.getSelected());
            }
            instrumentation.checkpoint("swipe diagonal=reply; vertical 52/82/220dp=copy, no carried overshoot");
        });
    }

    @Test
    public void firstStepNeeds44dpAndRearmingRetainsSelectionAnd36dpStep() throws Exception {
        withHelper(helper -> {
            int start = dp(100), anchor = start + dp(5);
            helper.start(ACTIONS, start);
            drag(helper, start);
            drag(helper, anchor);
            drag(helper, anchor + dp(44) - 1);
            assertSame(REPLY, helper.getSelected());
            drag(helper, anchor + dp(44));
            assertSame(COPY, helper.getSelected());
            helper.update(-dp(50) + 1, dp(260) + 1, dp(200));
            assertSame(COPY, helper.getSelected());
            drag(helper, dp(230));
            int newAnchor = dp(290);
            drag(helper, newAnchor);
            drag(helper, newAnchor + dp(36) - 1);
            assertSame(COPY, helper.getSelected());
            drag(helper, newAnchor + dp(36));
            assertSame(READ_MESSAGE, helper.getSelected());
            helper.start(ACTIONS, start);
            drag(helper, start);
            drag(helper, anchor);
            drag(helper, anchor + dp(36));
            assertSame(REPLY, helper.getSelected());
            instrumentation.checkpoint("swipe first=44dp; rearm keeps copy; next=36dp; new swipe resets");
        });
    }

    @Test
    public void reverseAndLoopRespectBothExpansionDirectionsBeforeFirstDraw() throws Exception {
        withHelper(helper -> {
            NaConfig.INSTANCE.getSwipeActionsLoop().changed(true);
            for (boolean reversed : new boolean[]{false, true}) {
                NaConfig.INSTANCE.getSwipeActionsReversed().changed(reversed);
                for (boolean upwards : new boolean[]{false, true}) {
                    int center = dp(upwards ? 450 : 100);
                    int forward = upwards == reversed ? 1 : -1;
                    helper.start(ACTIONS, center);
                    drag(helper, center);
                    int anchor = center - forward * dp(5);
                    drag(helper, anchor);
                    int wrapped = anchor - forward * dp(44);
                    drag(helper, wrapped);
                    assertSame(READ_MESSAGE, helper.getSelected());
                    drag(helper, wrapped + forward * dp(36));
                    assertSame(REPLY, helper.getSelected());
                }
            }
            instrumentation.checkpoint("swipe loop reply <-> read; both expansion directions, reversed on/off");
        });
    }

    @Test
    public void clampedEdgeConsumesMovementAndSingleOrEmptyActionsStayStable() throws Exception {
        withHelper(helper -> {
            int start = dp(150), edge = dp(60);
            helper.start(ACTIONS, start);
            drag(helper, start);
            drag(helper, start - dp(5));
            drag(helper, edge);
            assertSame(REPLY, helper.getSelected());
            drag(helper, edge + dp(36));
            assertSame(COPY, helper.getSelected());
            helper.start(Collections.singletonList(REPLY), start);
            drag(helper, start);
            drag(helper, start + dp(5));
            drag(helper, start + dp(200));
            assertSame(REPLY, helper.getSelected());
            helper.start(Collections.emptyList(), start);
            drag(helper, start);
            assertNull(helper.getSelected());
            instrumentation.checkpoint("swipe edge reanchored; single=reply; empty=null");
        });
    }
}
