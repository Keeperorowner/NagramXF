package org.telegram.ui;

import android.view.View;
import android.view.ViewGroup;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.junit.Test;
import org.telegram.messenger.MessagesController.DialogFilter;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Adapters.DialogsAdapter;

import java.util.ArrayList;

import static org.junit.Assert.*;
import static org.telegram.ui.CanaryRegressionTest.activity;
import static org.telegram.ui.CanaryRegressionTest.instrumentation;
import static org.telegram.ui.CanaryRegressionTest.onUi;

public class DialogListPortTest {
    private static final class Rows extends DialogsAdapter {
        final long base;

        Rows(long base) {
            super(null, activity, DialogsActivity.DIALOGS_TYPE_DEFAULT, 1, false, new ArrayList<>(), 0, null);
            this.base = base;
        }

        @Override public int getItemCount() { return 60; }
        @Override public int getItemViewType(int i) { return VIEW_TYPE_DIALOG; }
        @Override public TLRPC.Dialog getItem(int i) {
            TLRPC.Dialog dialog = new TLRPC.TL_dialog();
            dialog.id = base + i;
            return dialog;
        }
        @Override public int findDialogPosition(long id) {
            return id >= base && id < base + getItemCount() ? (int) (id - base) : -1;
        }
        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
            View child = new View(parent.getContext());
            child.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 80));
            return new RecyclerView.ViewHolder(child) {};
        }
        @Override public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {}
    }

    private static void layout(RecyclerView list) {
        list.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(520, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, 360, 520);
    }

    @Test
    public void switchingFoldersRestoresTheSameDialogDespiteNewRowsAndHeaderMotion() throws Exception {
        onUi(() -> {
            DialogsActivity.FolderPositions positions = new DialogsActivity.FolderPositions();
            DialogFilter all = new DialogFilter(), work = new DialogFilter();
            work.id = 71;
            RecyclerView list = new RecyclerView(activity);
            LinearLayoutManager manager = new LinearLayoutManager(activity);
            list.setLayoutManager(manager);
            list.setPadding(0, 44, 0, 0);
            list.setItemAnimator(null);
            list.setAdapter(new Rows(1000));
            manager.scrollToPositionWithOffset(12, -17);
            layout(list);
            positions.save(all, false, list, 1, -10);

            Rows other = new Rows(2000);
            list.setAdapter(other);
            assertFalse(positions.restore(work, false, other, manager, 0, 0));
            manager.scrollToPositionWithOffset(19, -15);
            layout(list);
            positions.save(work, false, list, 0, 0);

            Rows updated = new Rows(998);
            list.setAdapter(updated);
            assertTrue(positions.restore(all, false, updated, manager, 1, -28));
            layout(list);
            assertEquals(44 - 28 - 7, manager.findViewByPosition(14).getTop());
            list.setAdapter(other);
            assertTrue(positions.restore(work, false, other, manager, 0, 0));
            layout(list);
            assertEquals(44 - 15, manager.findViewByPosition(19).getTop());
            instrumentation.checkpoint("folders: restored dialog 1012 at row 14; independent second tab at row 19");
            return null;
        });
    }

    @Test
    public void folderAnchorDoesNotOverrideTopArchiveOrChangedFilterScope() throws Exception {
        onUi(() -> {
            DialogsActivity.FolderPositions positions = new DialogsActivity.FolderPositions();
            DialogFilter all = new DialogFilter();
            Rows rows = new Rows(100);
            RecyclerView list = new RecyclerView(activity);
            LinearLayoutManager manager = new LinearLayoutManager(activity);
            list.setLayoutManager(manager);
            list.setAdapter(rows);
            manager.scrollToPositionWithOffset(8, -12);
            layout(list);
            positions.save(all, false, list, 1, 0);
            assertFalse(positions.restore(all, true, rows, manager, 1, 0));
            assertFalse(positions.restore(all, false, new Rows(200), manager, 1, 0));
            assertFalse(positions.restore(all, false, new Rows(108), manager, 1, 0));
            all.locked = true;
            assertFalse(positions.restore(all, false, rows, manager, 1, 0));
            all.locked = false;
            assertTrue(positions.restore(all, false, rows, manager, 1, 0));
            manager.scrollToPositionWithOffset(1, 0);
            layout(list);
            positions.save(all, false, list, 1, 0);
            assertFalse(positions.restore(all, false, rows, manager, 1, 0));
            return null;
        });
    }

    @Test
    public void localPinsDoNotInheritChatQuotasOrChangeSyncedFolderCapacity() {
        for (int limit : new int[]{5, 10, 100}) {
            assertEquals(limit, DialogsActivity.pinCapacity(null, false, limit));
            assertTrue(DialogsActivity.pinCapacity(null, true, limit) > 100);
        }
        DialogFilter folder = new DialogFilter();
        folder.id = 71;
        for (long id = 1; id <= 99; id++) folder.alwaysShow.add(id);
        assertEquals(1, DialogsActivity.pinCapacity(folder, true, 10));
        folder.alwaysShow.add(100L);
        assertEquals(0, DialogsActivity.pinCapacity(folder, true, 10));
        folder.local = true;
        assertEquals(0, DialogsActivity.pinCapacity(folder, false, 10));
        assertTrue(DialogsActivity.pinCapacity(folder, true, 10) > 100);
    }
}
