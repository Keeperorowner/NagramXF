package org.telegram.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.telegram.SQLite.SQLiteDatabase;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessagesStorage;
import org.telegram.tgnet.TLRPC;

import java.util.Arrays;

public final class LocalPinSyncPortTest {
    private static TLRPC.TL_dialog dialog(long id, int folder) {
        TLRPC.TL_dialog dialog = new TLRPC.TL_dialog();
        dialog.id = id;
        dialog.folder_id = folder;
        return dialog;
    }

    @Test
    public void networkPageKeepsLocalOrderAndExplicitUnpinsOnlyInTheSameFolder() throws Exception {
        SQLiteDatabase db = new SQLiteDatabase(":memory:");
        try {
            db.executeFast("CREATE TABLE dialogs(did INTEGER PRIMARY KEY, folder_id INTEGER, pinned INTEGER)").stepThis().dispose();
            long secretId = DialogObject.makeEncryptedDialogId(42);
            db.executeFast("INSERT INTO dialogs VALUES(-930001,0,19),(930002,0,0),(930003,1,12),(930004,0,13),(" + secretId + ",0,8)").stepThis().dispose();

            TLRPC.TL_dialog channel = dialog(0, 0);
            channel.peer = new TLRPC.TL_peerChannel();
            channel.peer.channel_id = 930001;
            channel.unread_count = 7;
            TLRPC.TL_dialog unpinned = dialog(930002, 0);
            unpinned.pinned = true;
            TLRPC.TL_dialog archived = dialog(930003, 1);
            TLRPC.TL_dialog moved = dialog(930004, 1);
            TLRPC.TL_dialog secret = dialog(secretId, 0);
            MessagesStorage.restoreLocalDialogPins(db, Arrays.asList(channel, unpinned, archived, moved, secret));

            assertTrue(channel.pinned);
            assertEquals(19, channel.pinnedNum);
            assertEquals(7, channel.unread_count);
            assertFalse(unpinned.pinned);
            assertEquals(0, unpinned.pinnedNum);
            assertTrue(archived.pinned);
            assertEquals(12, archived.pinnedNum);
            assertFalse(moved.pinned);
            assertEquals(0, moved.pinnedNum);
            assertFalse(secret.pinned);
        } finally {
            db.close();
        }
    }
}
