package com.exteragram.messenger.plugins.ui.components;

import android.content.Context;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Emoji;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.EffectsTextView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

public class EmptyPluginsView extends FrameLayout {
    public static View createChannelPrompt(Context context, int currentAccount, Theme.ResourcesProvider resourcesProvider, Runnable openChannel) {
        FrameLayout view = new FrameLayout(context);
        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setGravity(Gravity.CENTER_HORIZONTAL);
        container.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(12), AndroidUtilities.dp(24), AndroidUtilities.dp(12));
        view.addView(container, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER));

        BackupImageView folder = new BackupImageView(context);
        folder.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        folder.setImageDrawable(Emoji.getEmojiDrawable("📂"));
        MediaDataController.getInstance(currentAccount).setPlaceholderImage(folder, "AnimatedEmojies", "📂", "100_100");
        container.addView(folder, LayoutHelper.createLinear(100, 100, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 20));

        TextView title = new TextView(context);
        title.setText(LocaleController.getString(R.string.PluginsEmptyTitle));
        title.setTextSize(20);
        title.setTypeface(AndroidUtilities.bold());
        title.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
        title.setGravity(Gravity.CENTER);
        container.addView(title, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextView description = new TextView(context);
        description.setText(LocaleController.getString(R.string.PluginsEmptyChannelHint));
        description.setTextSize(14);
        description.setTextColor(Theme.getColor(Theme.key_emptyListPlaceholder, resourcesProvider));
        description.setGravity(Gravity.CENTER);
        container.addView(description, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 8, 0, 0));

        ButtonWithCounterView button = new ButtonWithCounterView(context, resourcesProvider).setRound();
        CharSequence label = LocaleController.getString(R.string.PluginsOpenChannel);
        button.setText(label);
        button.setContentDescription(label);
        button.setFocusable(true);
        button.setPadding(AndroidUtilities.dp(24), 0, AndroidUtilities.dp(24), 0);
        button.setMinWidth(AndroidUtilities.dp(230));
        button.setOnClickListener(v -> openChannel.run());
        container.addView(button, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 48, Gravity.CENTER_HORIZONTAL, 0, 20, 0, 0));
        return view;
    }

    private final BackupImageView backupImageView;
    private final EffectsTextView textView;

    public EmptyPluginsView(Context context) {
        this(context, null);
    }

    public EmptyPluginsView(Context context, Theme.ResourcesProvider resourcesProvider) {
        super(context);

        LinearLayout container = new LinearLayout(context);
        container.setPadding(AndroidUtilities.dp(20), 0, AndroidUtilities.dp(20), 0);
        container.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setClipChildren(false);
        container.setClipToPadding(false);

        backupImageView = new BackupImageView(context);
        container.addView(backupImageView, LayoutHelper.createLinear(100, 100, android.view.Gravity.CENTER_HORIZONTAL, 0, 0, 0, 20));

        textView = new EffectsTextView(context, resourcesProvider);
        textView.setTextSize(1, 14);
        textView.setTextColor(Theme.getColor(Theme.key_emptyListPlaceholder, resourcesProvider));
        textView.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        textView.setTypeface(AndroidUtilities.regular());
        textView.setMovementMethod(new AndroidUtilities.LinkMovementMethodMy());
        textView.setLinkTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteLinkText, resourcesProvider));
        textView.setText(LocaleController.getString(R.string.NoResult));
        container.addView(textView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, android.view.Gravity.CENTER_HORIZONTAL));

        addView(container, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, android.view.Gravity.CENTER));
        setOnTouchListener(new OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                return true;
            }
        });
    }

    @Override
    public boolean hasOverlappingRendering() {
        return false;
    }

    public void setText(CharSequence text) {
        textView.setText(text);
    }

    public BackupImageView getBackupImageView() {
        return backupImageView;
    }
}
