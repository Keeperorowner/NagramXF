package com.exteragram.messenger.preferences.chats;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.core.content.ContextCompat;

import com.exteragram.messenger.preferences.BasePreferencesActivity;
import com.exteragram.messenger.preferences.chats.components.SwipeActionsCell;
import com.exteragram.messenger.utils.chats.SwipeAction;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.util.ArrayList;
import java.util.List;

import xyz.nextalone.nagram.NaConfig;

public class SwipeActionsPreferencesActivity extends BasePreferencesActivity {

    private static final int ID_PREVIEW = 1;
    private static final int ID_LOOP = 2;
    private static final int ID_REVERSED = 3;
    private static final int ID_ACTION_BASE = 100;

    private SwipeActionsCell previewCell;
    private Drawable reorderIcon;

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    protected CharSequence getTitle() {
        return LocaleController.getString(R.string.SwipeActions);
    }

    @Override
    public View createView(Context context) {
        previewCell = new SwipeActionsCell(context);
        View view = super.createView(context);
        listView.allowReorder(true);
        listView.listenReorder(this::onReorder);
        return view;
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        if (reorderIcon == null && getContext() != null) {
            reorderIcon = ContextCompat.getDrawable(getContext(), R.drawable.list_reorder);
        }

        items.add(UItem.asCustom(ID_PREVIEW, previewCell));
        items.add(UItem.asShadow(LocaleController.getString(R.string.SwipeActionsInfo)));

        adapter.whiteSectionStart();
        items.add(UItem.asHeader(LocaleController.getString(R.string.SwipeActionsBehavior)));
        items.add(UItem.asCheck(ID_LOOP, LocaleController.getString(R.string.SwipeActionsLoop))
                .setChecked(NaConfig.INSTANCE.getSwipeActionsLoop().Bool()));
        items.add(UItem.asCheck(ID_REVERSED, LocaleController.getString(R.string.SwipeActionsReversed))
                .setChecked(NaConfig.INSTANCE.getSwipeActionsReversed().Bool()));
        adapter.whiteSectionEnd();
        items.add(UItem.asShadow(LocaleController.getString(R.string.SwipeActionsBehaviorInfo)));

        List<SwipeAction> enabled = SwipeAction.enabled();
        addSection(items, adapter, LocaleController.getString(R.string.SwipeActionsEnabled), enabled, true);
        items.add(UItem.asShadow(LocaleController.getString(R.string.SwipeActionsOrderInfo)));

        List<SwipeAction> disabled = SwipeAction.disabled();
        if (!disabled.isEmpty()) {
            addSection(items, adapter, LocaleController.getString(R.string.SwipeActionsDisabled), disabled, false);
            items.add(UItem.asShadow(null));
        }
    }

    private void addSection(ArrayList<UItem> items, UniversalAdapter adapter, String header, List<SwipeAction> actions, boolean reorderable) {
        adapter.whiteSectionStart();
        items.add(UItem.asHeader(header));
        if (reorderable) {
            adapter.reorderSectionStart();
        }
        for (SwipeAction action : actions) {
            UItem item = UItem.asButton(ID_ACTION_BASE + action.ordinal(), action.iconRes, LocaleController.getString(action.titleRes));
            if (reorderable) {
                item.object2 = reorderIcon;
            }
            items.add(item);
        }
        if (reorderable) {
            adapter.reorderSectionEnd();
        }
        adapter.whiteSectionEnd();
    }

    private void onReorder(int sectionId, ArrayList<UItem> uItems) {
        if (sectionId != 0) {
            return;
        }
        ArrayList<SwipeAction> reordered = new ArrayList<>();
        for (UItem item : uItems) {
            SwipeAction action = fromId(item.id);
            if (action != null) {
                reordered.add(action);
            }
        }
        SwipeAction.setEnabled(reordered);
        refresh();
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id == ID_LOOP) {
            boolean next = !NaConfig.INSTANCE.getSwipeActionsLoop().Bool();
            NaConfig.INSTANCE.getSwipeActionsLoop().setConfigBool(next);
            refresh();
            return;
        }
        if (item.id == ID_REVERSED) {
            boolean next = !NaConfig.INSTANCE.getSwipeActionsReversed().Bool();
            NaConfig.INSTANCE.getSwipeActionsReversed().setConfigBool(next);
            refresh();
            return;
        }
        SwipeAction action = fromId(item.id);
        if (action == null) {
            return;
        }
        action.setEnabled(!action.isEnabled());
        refresh();
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }

    private void refresh() {
        if (previewCell != null) {
            previewCell.updateActions();
        }
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    private SwipeAction fromId(int id) {
        int ordinal = id - ID_ACTION_BASE;
        SwipeAction[] values = SwipeAction.values();
        if (ordinal < 0 || ordinal >= values.length) {
            return null;
        }
        return values[ordinal];
    }
}
