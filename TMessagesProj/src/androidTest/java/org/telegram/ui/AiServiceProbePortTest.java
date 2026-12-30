package org.telegram.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.telegram.ui.CanaryRegressionTest.activity;
import static org.telegram.ui.CanaryRegressionTest.onUi;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.text.TextUtils;

import com.exteragram.messenger.ai.data.Service;
import com.exteragram.messenger.ai.network.GenerationCallback;
import com.exteragram.messenger.ai.ui.activities.EditServiceActivity;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.Cells.EditTextCell;
import org.telegram.ui.Components.UItem;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;

/** Exercises the editor's real actions with an in-memory transport and no clipboard or service store. */
public final class AiServiceProbePortTest {
    private static final int PROBE = R.string.AIChatTestConnection;
    private static final int SAVE = R.string.AIChatTestAndSave;

    private static final class Editor extends EditServiceActivity {
        final EditTextCell model;
        final ArrayList<GenerationCallback> calls = new ArrayList<>();
        Service tested, saved;
        int lookups, saves, successes, errors, lastError, cancellations;
        Dialog progress;

        Editor(Service service) throws Exception {
            super(service);
            Method fields = EditServiceActivity.class.getDeclaredMethod("createFields", Context.class);
            fields.setAccessible(true);
            fields.invoke(this, activity);
            Method init = EditServiceActivity.class.getDeclaredMethod("initializeState");
            init.setAccessible(true);
            init.invoke(this);
            Field cell = EditServiceActivity.class.getDeclaredField("modelCell");
            cell.setAccessible(true);
            model = (EditTextCell) cell.get(this);
            isPaused = false;
        }

        @Override public Activity getParentActivity() { return activity; }

        @Override public Dialog showDialog(Dialog dialog, Dialog.OnDismissListener listener) {
            progress = dialog;
            dialog.setOnDismissListener(listener);
            dialog.show();
            return dialog;
        }

        @Override protected Runnable sendTestRequest(Service service, GenerationCallback callback) {
            tested = service;
            calls.add(callback);
            return () -> cancellations++;
        }

        @Override protected Service findExistingService(Service service) {
            lookups++;
            return null;
        }

        @Override protected void saveVerifiedService(Service service) {
            saves++;
            saved = service;
        }

        @Override protected void showTestResult(boolean success, int code, String message) {
            if (success) successes++;
            else { errors++; lastError = code; }
        }

        UItem row(int label) {
            ArrayList<UItem> items = new ArrayList<>();
            fillItems(items, null);
            for (UItem item : items) {
                if (TextUtils.equals(LocaleController.getString(label), item.text)) return item;
            }
            return null;
        }

        void click(int label) {
            UItem item = row(label);
            assertNotNull(item);
            onClick(item, null, 0, 0, 0);
        }
    }

    private final Service original = new Service("saved", "https://probe.invalid/v1", "example", "placeholder", Service.PROTOCOL_CLAUDE, true);
    private Editor editor;

    @Before public void openEditor() throws Exception {
        editor = onUi(() -> new Editor(original));
    }

    @After public void closeEditor() throws Exception {
        if (editor != null) onUi(() -> {
            editor.onPause();
            if (editor.progress != null) editor.progress.dismiss();
            return null;
        });
    }

    @Test public void unchangedAndEditedServicesCanBeProbedWithoutSavingOrSelecting() throws Exception {
        onUi(() -> {
            assertNull(editor.row(SAVE));
            editor.click(PROBE);
            assertNotSame(original, editor.tested);
            assertEquals(original, editor.tested);
            assertTrue(editor.tested.isReasoningEnabled());
            assertFalse(editor.row(PROBE).enabled);
            editor.click(PROBE);
            assertEquals(1, editor.calls.size());
            editor.calls.get(0).onResponse("ok");
            editor.calls.get(0).onError(500, null);
            return null;
        });
        onUi(() -> {
            assertEquals(1, editor.successes);
            assertEquals(0, editor.errors);
            assertTrue(editor.row(PROBE).enabled);
            assertNull(editor.row(SAVE));
            editor.model.editText.setText("draft");
            assertTrue(editor.row(SAVE).enabled);
            editor.click(PROBE);
            assertEquals("draft", editor.tested.getModel());
            assertFalse(editor.row(SAVE).enabled);
            editor.click(SAVE);
            editor.calls.get(1).onResponse("ok");
            return null;
        });
        onUi(() -> {
            assertEquals(2, editor.successes);
            assertEquals(0, editor.saves);
            assertTrue(editor.row(SAVE).enabled);
            editor.click(PROBE);
            editor.calls.get(2).onError(401, null);
            return null;
        });
        onUi(() -> {
            assertEquals(1, editor.errors);
            assertEquals(401, editor.lastError);
            assertEquals(0, editor.lookups);
            assertEquals(0, editor.saves);
            assertEquals("example", original.getModel());
            assertEquals("draft", editor.model.getText().toString());
            assertTrue(editor.row(SAVE).enabled);
            assertTrue(editor.row(PROBE).enabled);
            return null;
        });
    }

    @Test public void canceledOrSupersededRequestsCannotSaveOrConsumeAnotherResult() throws Exception {
        onUi(() -> {
            editor.model.editText.setText("draft");
            editor.click(SAVE);
            editor.calls.get(0).onResponse("late");
            editor.model.editText.setText("replacement");
            assertEquals(1, editor.cancellations);
            editor.click(PROBE);
            editor.calls.get(0).onError(401, null);
            return null;
        });
        onUi(() -> {
            assertEquals(0, editor.saves);
            assertEquals(0, editor.errors);
            assertFalse(editor.row(PROBE).enabled);
            assertTrue(editor.progress.isShowing());
            editor.progress.cancel();
            editor.calls.get(1).onResponse("late");
            return null;
        });
        onUi(() -> {
            assertEquals(2, editor.cancellations);
            assertEquals(0, editor.successes);
            editor.click(SAVE);
            editor.calls.get(2).onError(503, null);
            editor.calls.get(2).onResponse("late");
            return null;
        });
        onUi(() -> {
            assertEquals(503, editor.lastError);
            assertEquals(0, editor.saves);
            editor.click(SAVE);
            editor.calls.get(3).onResponse("ok");
            editor.calls.get(3).onResponse("duplicate");
            return null;
        });
        onUi(() -> {
            assertEquals(1, editor.saves);
            assertEquals("replacement", editor.saved.getModel());
            assertEquals(original.getId(), editor.saved.getId());
            editor.click(SAVE);
            editor.calls.get(4).onResponse("late");
            editor.onPause();
            return null;
        });
        onUi(() -> {
            assertEquals(1, editor.saves);
            assertEquals(3, editor.cancellations);
            assertEquals(0, editor.successes);
            return null;
        });
    }
}
