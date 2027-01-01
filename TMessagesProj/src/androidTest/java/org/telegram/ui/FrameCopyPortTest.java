package org.telegram.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.view.PixelCopy;

import org.junit.Test;

import java.util.function.IntConsumer;

public final class FrameCopyPortTest {
    private static final class Capture {
        final Object selected = new Object();
        Object current = selected;
        Bitmap target, saved;
        IntConsumer result;
        int saves, failures;
        Throwable failure;
        RuntimeException rejectSave;
        final PhotoViewer.FrameCopy copy = new PhotoViewer.FrameCopy(() -> current == selected, bitmap -> {
            if (rejectSave != null) throw rejectSave;
            saves++;
            saved = bitmap;
        }, error -> {
            failures++;
            failure = error;
        });

        Bitmap allocate() {
            return target = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
        }

        void start() {
            copy.capture(this::allocate, (bitmap, done) -> result = done);
        }
    }

    @Test
    public void switchingBeforeFallbackSkipsCaptureAndSwitchingDuringCaptureDiscardsResult() {
        Capture before = new Capture();
        before.current = new Object();
        before.start();
        assertNull(before.target);
        assertNull(before.result);
        assertEquals(0, before.saves);
        assertEquals(0, before.failures);

        for (int result : new int[]{PixelCopy.SUCCESS, PixelCopy.ERROR_SOURCE_INVALID}) {
            Capture during = new Capture();
            during.start();
            assertFalse(during.target.isRecycled());
            during.current = new Object();
            during.result.accept(result);
            assertTrue(during.target.isRecycled());
            assertEquals(0, during.saves);
            assertEquals(0, during.failures);
        }
    }

    @Test
    public void pixelErrorsNeverHandOffTheDestinationEvenWithALateSuccess() {
        for (int result : new int[]{PixelCopy.ERROR_UNKNOWN, PixelCopy.ERROR_TIMEOUT, PixelCopy.ERROR_SOURCE_NO_DATA,
                PixelCopy.ERROR_SOURCE_INVALID, PixelCopy.ERROR_DESTINATION_INVALID}) {
            Capture capture = new Capture();
            capture.start();
            capture.result.accept(result);
            capture.result.accept(PixelCopy.SUCCESS);
            assertEquals(0, capture.saves);
            assertEquals(1, capture.failures);
            assertTrue(capture.target.isRecycled());
        }
    }

    @Test
    public void missingFrameAndCaptureExceptionsFailWithoutCopyingOrLeaking() {
        Capture missing = new Capture();
        missing.copy.capture(() -> null, (bitmap, done) -> missing.result = done);
        assertNull(missing.result);
        assertEquals(0, missing.saves);
        assertEquals(1, missing.failures);

        Capture allocation = new Capture();
        OutOfMemoryError exhausted = new OutOfMemoryError("synthetic allocation failure");
        allocation.copy.capture(() -> { throw exhausted; }, null);
        assertSame(exhausted, allocation.failure);
        assertEquals(0, allocation.saves);

        Capture request = new Capture();
        IllegalArgumentException invalid = new IllegalArgumentException("synthetic surface loss");
        request.copy.capture(request::allocate, (bitmap, done) -> { throw invalid; });
        assertSame(invalid, request.failure);
        assertEquals(0, request.saves);
        assertTrue(request.target.isRecycled());

        Capture handoff = new Capture();
        handoff.start();
        handoff.rejectSave = new IllegalStateException("synthetic encoder rejection");
        handoff.result.accept(PixelCopy.SUCCESS);
        assertSame(handoff.rejectSave, handoff.failure);
        assertEquals(0, handoff.saves);
        assertTrue(handoff.target.isRecycled());
    }

    @Test
    public void onlySuccessfulSurfaceOrTextureCaptureTransfersOwnershipOnce() {
        for (boolean surface : new boolean[]{true, false}) {
            Capture capture = new Capture();
            try {
                if (surface) {
                    capture.start();
                    assertEquals(0, capture.saves);
                    capture.result.accept(PixelCopy.SUCCESS);
                    capture.result.accept(PixelCopy.ERROR_TIMEOUT);
                } else {
                    capture.copy.capture(capture::allocate, null);
                }
                assertEquals(1, capture.saves);
                assertSame(capture.target, capture.saved);
                assertFalse(capture.saved.isRecycled());
                assertEquals(0, capture.failures);
            } finally {
                if (capture.target != null) capture.target.recycle();
            }
        }
    }
}
