package com.exteragram.messenger.utils.chats;

import android.text.TextUtils;

import androidx.annotation.DrawableRes;
import androidx.annotation.StringRes;

import org.telegram.messenger.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import xyz.nextalone.nagram.NaConfig;

public enum SwipeAction {
    REACTION(1, R.string.SwipeActionsReaction, R.drawable.msg_reactions2),
    REPLY(2, R.string.Reply, R.drawable.menu_reply),
    COPY(3, R.string.Copy, R.drawable.msg_copy),
    FORWARD(4, R.string.Forward, R.drawable.msg_forward),
    EDIT(5, R.string.Edit, R.drawable.msg_edit),
    SAVE(6, R.string.AddToSavedMessages, R.drawable.msg_saved),
    REPEAT(7, R.string.Repeat, R.drawable.msg_repeat),
    DELETE(8, R.string.Delete, R.drawable.msg_delete),
    TRANSLATE(9, R.string.TranslateMessage, R.drawable.msg_translate),
    READ_MESSAGE(10, R.string.SwipeActionsReadMessage, R.drawable.msg_view_file);

    public final int id;
    @StringRes
    public final int titleRes;
    @DrawableRes
    public final int iconRes;

    private static String cachedRaw;
    private static List<SwipeAction> cachedEnabled;

    SwipeAction(int id, @StringRes int titleRes, @DrawableRes int iconRes) {
        this.id = id;
        this.titleRes = titleRes;
        this.iconRes = iconRes;
    }

    public boolean isEnabled() {
        return enabled().contains(this);
    }

    public void setEnabled(boolean enable) {
        List<SwipeAction> list = new ArrayList<>(enabled());
        if (enable) {
            if (!list.contains(this)) {
                list.add(this);
            }
        } else {
            list.remove(this);
        }
        setEnabled(list);
    }

    public static SwipeAction fromId(int id) {
        for (SwipeAction action : values()) {
            if (action.id == id) {
                return action;
            }
        }
        return null;
    }

    public static List<SwipeAction> enabled() {
        String raw = NaConfig.INSTANCE.getSwipeActions().String();
        if (raw == null) {
            raw = "";
        }
        if (cachedEnabled != null && raw.equals(cachedRaw)) {
            return cachedEnabled;
        }
        List<SwipeAction> result = new ArrayList<>();
        if (!TextUtils.isEmpty(raw)) {
            Set<SwipeAction> seen = new LinkedHashSet<>();
            for (String part : raw.split(",")) {
                String trimmed = part.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                try {
                    SwipeAction action = fromId(Integer.parseInt(trimmed));
                    if (action != null && seen.add(action)) {
                        result.add(action);
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        cachedRaw = raw;
        cachedEnabled = Collections.unmodifiableList(result);
        return cachedEnabled;
    }

    public static List<SwipeAction> disabled() {
        List<SwipeAction> enabledList = enabled();
        List<SwipeAction> result = new ArrayList<>();
        for (SwipeAction action : values()) {
            if (!enabledList.contains(action)) {
                result.add(action);
            }
        }
        return result;
    }

    public static void setEnabled(List<SwipeAction> actions) {
        StringBuilder sb = new StringBuilder();
        Set<SwipeAction> seen = new LinkedHashSet<>();
        if (actions != null) {
            for (SwipeAction action : actions) {
                if (action == null || !seen.add(action)) {
                    continue;
                }
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(action.id);
            }
        }
        String serialized = sb.toString();
        NaConfig.INSTANCE.getSwipeActions().setConfigString(serialized);
        cachedRaw = serialized;
        cachedEnabled = Collections.unmodifiableList(new ArrayList<>(seen));
    }
}
