package com.radolyn.ayugram.messages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

public class AyuAttachmentTrimmerTest {
    private static final int FILE_SIZE = 10;

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private final List<List<String>> batches = new ArrayList<>();

    /** Files are created oldest first. */
    private File[] createFiles(int count) throws IOException {
        File[] files = new File[count];
        for (int i = 0; i < count; i++) {
            files[i] = folder.newFile("file" + i);
            Files.write(files[i].toPath(), new byte[FILE_SIZE]);
            assertTrue(files[i].setLastModified(1_600_000_000_000L + i * 10_000L));
        }
        return files;
    }

    @Test
    public void deletesOldestFilesUntilTheFolderFits() throws IOException {
        File[] files = createFiles(5);
        File[] shuffled = files.clone();
        Collections.reverse(Arrays.asList(shuffled));

        assertEquals(30, AyuAttachmentTrimmer.trim(shuffled, () -> 25, null, File::delete, batches::add));

        assertFalse(files[0].exists());
        assertFalse(files[1].exists());
        assertFalse(files[2].exists());
        assertTrue(files[3].exists());
        assertTrue(files[4].exists());
        assertEquals(Collections.singletonList(Arrays.asList(
                files[0].getAbsolutePath(), files[1].getAbsolutePath(), files[2].getAbsolutePath())), batches);
    }

    @Test
    public void deletedPathsAreReportedInBatchesInsteadOfOneByOne() throws IOException {
        int count = AyuAttachmentTrimmer.BATCH_SIZE * 2 + 1;

        AyuAttachmentTrimmer.trim(createFiles(count), () -> 0, null, File::delete, batches::add);

        assertEquals(3, batches.size());
        assertEquals(AyuAttachmentTrimmer.BATCH_SIZE, batches.get(0).size());
        assertEquals(AyuAttachmentTrimmer.BATCH_SIZE, batches.get(1).size());
        assertEquals(1, batches.get(2).size());
    }

    @Test
    public void raisingTheLimitStopsARunningTrim() throws IOException {
        File[] files = createFiles(4);
        AtomicLong limit = new AtomicLong(0);

        AyuAttachmentTrimmer.trim(files, limit::get, null, file -> {
            limit.set(Long.MAX_VALUE);
            return file.delete();
        }, batches::add);

        assertFalse(files[0].exists());
        assertTrue(files[1].exists());
        assertEquals(1, batches.size());
    }

    @Test
    public void keptAndUndeletableFilesAreNotReported() throws IOException {
        File[] files = createFiles(3);
        File keep = files[2];
        File locked = files[0];

        AyuAttachmentTrimmer.trim(files.clone(), () -> 0, keep, file -> !file.equals(locked) && file.delete(), batches::add);

        assertTrue(keep.exists());
        assertTrue(locked.exists());
        assertEquals(Collections.singletonList(Collections.singletonList(files[1].getAbsolutePath())), batches);
    }

    @Test
    public void aLateTrimLeavesNewerSavesAlone() throws IOException {
        File[] files = createFiles(4);
        File older = files[0];
        File first = files[1];
        File second = files[2];
        File sameTime = files[3];
        assertTrue(sameTime.setLastModified(first.lastModified()));

        // Both trims were queued after both saves; either file alone exceeds the limit.
        AyuAttachmentTrimmer.trim(files.clone(), () -> 5, first, File::delete, batches::add);
        assertFalse(older.exists());
        assertTrue(first.exists());
        assertTrue(second.exists());
        assertTrue(sameTime.exists());

        AyuAttachmentTrimmer.trim(new File[]{first, second, sameTime}, () -> 5, second, File::delete, batches::add);
        assertFalse(first.exists());
        assertFalse(sameTime.exists());
        assertTrue(second.exists());
    }

    @Test
    public void aTrimWhoseFileIsGoneDeletesNothing() throws IOException {
        File[] files = createFiles(2);

        assertEquals(0, AyuAttachmentTrimmer.trim(files.clone(), () -> 0, new File(folder.getRoot(), "gone"), File::delete, batches::add));

        assertTrue(files[0].exists());
        assertTrue(files[1].exists());
    }

    @Test
    public void aFileSavedAgainKeepsItsReferences() throws IOException {
        File[] files = createFiles(2);

        AyuAttachmentTrimmer.trim(files.clone(), () -> 0, null, file -> {
            if (!file.delete()) return false;
            if (file.equals(files[1])) {
                try {
                    return files[0].createNewFile();
                } catch (IOException e) {
                    throw new AssertionError(e);
                }
            }
            return true;
        }, batches::add);

        assertEquals(Collections.singletonList(Collections.singletonList(files[1].getAbsolutePath())), batches);
    }

    @Test
    public void pathsDeletedBeforeAFailureAreStillReported() throws IOException {
        File[] files = createFiles(2);
        try {
            AyuAttachmentTrimmer.trim(files.clone(), () -> 0, null, file -> {
                if (file.equals(files[1])) throw new IllegalStateException();
                return file.delete();
            }, batches::add);
        } catch (IllegalStateException expected) {
        }
        assertEquals(Collections.singletonList(Collections.singletonList(files[0].getAbsolutePath())), batches);
    }

    @Test
    public void missingPathsAreBatchedAndExistingFilesLeftOut() throws IOException {
        File existing = createFiles(1)[0];
        List<String> paths = new ArrayList<>();
        paths.add(existing.getAbsolutePath());
        for (int i = 0; i < AyuAttachmentTrimmer.BATCH_SIZE; i++) {
            paths.add(new File(folder.getRoot(), "missing" + i).getAbsolutePath());
        }

        AyuAttachmentTrimmer.reportMissing(paths, batches::add);

        assertEquals(2, batches.size());
        assertEquals(AyuAttachmentTrimmer.BATCH_SIZE - 1, batches.get(0).size());
        assertFalse(batches.get(0).contains(existing.getAbsolutePath()));
        assertEquals(1, batches.get(1).size());
    }
}
