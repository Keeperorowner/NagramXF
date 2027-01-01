package com.radolyn.ayugram.messages;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/** Deletes the oldest attachments until the folder fits the limit, reporting deleted paths in batches. */
final class AyuAttachmentTrimmer {
    /** Stays below the 999 bind variables SQLite allows on older Android versions. */
    static final int BATCH_SIZE = 500;

    private AyuAttachmentTrimmer() {
    }

    /**
     * @param limit    read before every deletion, so raising the limit stops a trim that is already running
     * @param keepFile the save this trim belongs to, or null. Only older files are deleted: a trim may run late,
     *                 and files saved in the meantime are left to their own trims
     * @return total size of the deleted files
     */
    static long trim(File[] files, LongSupplier limit, File keepFile, Predicate<File> delete, Consumer<List<String>> onDeleted) {
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));

        long currentSize = 0L;
        for (File file : files) {
            currentSize += Math.max(0L, file.length());
        }

        String keepPath = keepFile == null ? null : keepFile.getAbsolutePath();
        long keepModified = keepFile == null ? Long.MAX_VALUE : keepFile.lastModified();
        long deletedSize = 0L;
        List<String> deletedPaths = new ArrayList<>();
        try {
            for (File file : files) {
                if (currentSize <= limit.getAsLong()) {
                    break;
                }
                String path = file.getAbsolutePath();
                if (path.equals(keepPath) || file.lastModified() >= keepModified) {
                    continue;
                }
                long fileLength = Math.max(0L, file.length());
                if (!file.exists() || !delete.test(file)) {
                    continue;
                }
                currentSize -= fileLength;
                deletedSize += fileLength;
                deletedPaths.add(path);
                if (deletedPaths.size() >= BATCH_SIZE) {
                    reportMissing(deletedPaths, onDeleted);
                    deletedPaths.clear();
                }
            }
        } finally {
            reportMissing(deletedPaths, onDeleted);
        }
        return deletedSize;
    }

    /** Passes the paths on in batches, leaving out files that were saved again under the same name. */
    static void reportMissing(List<String> paths, Consumer<List<String>> onMissing) {
        for (int i = 0; i < paths.size(); i += BATCH_SIZE) {
            List<String> batch = new ArrayList<>(paths.subList(i, Math.min(i + BATCH_SIZE, paths.size())));
            batch.removeIf(path -> new File(path).exists());
            if (!batch.isEmpty()) {
                onMissing.accept(batch);
            }
        }
    }
}
