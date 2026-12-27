package org.telegram.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;
import org.telegram.messenger.support.SparseLongArray;

public final class SaveFeedbackPortTest {
    private static final long SELF = 900701L;

    /** Records the callback only; no account, message helper or network is used. */
    private static final class Batch {
        ChatActivity.SaveFeedback receipt;
        SparseLongArray confirmed;
        int completions;
        int error;
        String reason;

        void start(long self, long target, int count, int result) {
            ChatActivity.SaveFeedback.submit(self, target, count, (peer, callback) -> {
                assertEquals(SELF, peer.longValue());
                assertNull(receipt);
                receipt = callback;
                return result;
            }, this::finish);
        }

        void finish(SparseLongArray ids, int code, String reason) {
            completions++;
            confirmed = ids;
            error = code;
            this.reason = reason;
        }
    }

    @Test
    public void emptySelectionAndInvalidDestinationsNeverDispatch() {
        for (long[] sample : new long[][]{{0, 0, 1}, {SELF, 0, 1}, {SELF, SELF + 1, 1}, {SELF, SELF, 0}}) {
            Batch batch = new Batch();
            batch.start(sample[0], sample[1], (int) sample[2], 0);
            assertNull(batch.receipt);
            assertEquals(1, batch.completions);
            assertNull(batch.confirmed);
        }
    }

    @Test
    public void immediateRejectionWinsOverReceiptsAndLateErrors() {
        Batch batch = new Batch();
        batch.start(SELF, SELF, 1, 7);
        batch.receipt.onSaved(SELF, 11, 901L);
        batch.receipt.run(0, "late");
        assertEquals(1, batch.completions);
        assertNull(batch.confirmed);
        assertEquals(7, batch.error);
        assertNull(batch.reason);

        Batch synchronous = new Batch();
        ChatActivity.SaveFeedback.submit(SELF, SELF, 1, (peer, callback) -> {
            callback.onSaved(peer, 12, 902L);
            assertEquals(0, synchronous.completions);
            return 8;
        }, synchronous::finish);
        assertEquals(1, synchronous.completions);
        assertNull(synchronous.confirmed);
        assertEquals(8, synchronous.error);
    }

    @Test
    public void queueAdmissionAndPartialReceiptsNeverReportSuccess() {
        for (String reason : new String[]{null, "synthetic failure"}) {
            Batch batch = new Batch();
            batch.start(SELF, SELF, 2, 0);
            assertEquals(0, batch.completions);
            batch.receipt.onSaved(SELF, 14, 904L);
            assertEquals(0, batch.completions);
            batch.receipt.run(0, reason);
            batch.receipt.onSaved(SELF, 15, 905L);
            batch.receipt.run(7, null);
            assertEquals(1, batch.completions);
            assertNull(batch.confirmed);
            assertEquals(0, batch.error);
            assertEquals(reason, batch.reason);
        }
    }

    @Test
    public void onlyDistinctSelfReceiptsCompleteAnOutOfOrderSelection() {
        Batch batch = new Batch();
        batch.start(SELF, SELF, 101, 0);
        batch.receipt.onSaved(SELF + 1, 1, 9001L);
        batch.receipt.onSaved(SELF, 0, 9002L);
        batch.receipt.onSaved(SELF, 1, 0);
        for (int id = 101; id >= 2; id--) batch.receipt.onSaved(SELF, id, -1000L - id);
        batch.receipt.onSaved(SELF, 2, -1002L);
        batch.receipt.onSaved(SELF, 2, 9003L);
        batch.receipt.onSaved(SELF, 1, -1002L);
        assertEquals(0, batch.completions);
        batch.receipt.onSaved(SELF, 1, -1001L);
        batch.receipt.onSaved(SELF, 102, 9004L);
        batch.receipt.run(0, "late");
        assertEquals(1, batch.completions);
        assertEquals(101, batch.confirmed.size());
        for (int id = 1; id <= 101; id++) assertEquals(-1000L - id, batch.confirmed.get(id));
    }

    @Test
    public void concurrentSavesKeepIndependentTagTargets() {
        Batch first = new Batch(), second = new Batch();
        first.start(SELF, SELF, 2, 0);
        second.start(SELF, SELF, 1, 0);
        first.receipt.onSaved(SELF, 101, 11L);
        second.receipt.onSaved(SELF, 103, 13L);
        assertNotNull(second.confirmed);
        assertEquals(0, first.completions);
        first.receipt.onSaved(SELF, 102, 12L);
        assertEquals(2, first.confirmed.size());
        assertEquals(0, first.confirmed.get(103));
        assertEquals(1, second.confirmed.size());
        assertEquals(13L, second.confirmed.get(103));
    }
}
