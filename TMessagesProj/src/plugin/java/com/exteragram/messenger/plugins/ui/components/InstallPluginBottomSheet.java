package com.exteragram.messenger.plugins.ui.components;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Build;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.style.StrikethroughSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowInsetsCompat;

import com.exteragram.messenger.ExteraConfig;
import com.exteragram.messenger.badges.BadgesController;
import com.exteragram.messenger.plugins.Plugin;
import com.exteragram.messenger.plugins.PluginsConstants;
import com.exteragram.messenger.plugins.PluginsController;
import com.exteragram.messenger.plugins.PythonPluginsEngine;
import com.exteragram.messenger.plugins.ui.PluginSettingsTranslation;
import com.exteragram.messenger.utils.text.LocaleUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.TLGen_InputStickerSet_inputStickerSetShortName;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.BottomSheetWithRecyclerListView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CheckBox2;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;
import org.telegram.ui.Stories.recorder.HintView2;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import tw.nekomimi.nekogram.TextViewEffects;
import tw.nekomimi.nekogram.helpers.MessageHelper;

public class InstallPluginBottomSheet extends BottomSheetWithRecyclerListView {
    private static final int OPEN_FILE = 1;
    private static final int TRANSLATE = 2;

    private final List<View> rows = new ArrayList<>();
    private final PluginSettingsTranslation translation = PluginSettingsTranslation.createSession();
    private final List<String> translatableTexts = new ArrayList<>(2);
    private final String originalTitle;
    private final String originalDescription;
    private final TextView titleView;
    private final TextViewEffects descriptionView;
    private final PluginTranslateButton translateButton;
    private final PluginTranslateButton expandedTranslateButton;
    private final ActionBarMenuItem expandedTranslateItem;
    private final LinearLayout headerActions;
    private final PluginSettingsTranslation.Listener translationListener = this::onTranslationChanged;
    private UniversalAdapter adapter;
    private boolean startingTranslation;
    private HintView2 currentHint;
    private String displayedDescription;
    private boolean enableAfterInstallation;

    @NonNull
    @Override
    protected WindowInsetsCompat onApplyWindowInsetsToRoot(@NonNull View view, @NonNull WindowInsetsCompat insets) {
        // Keep the footer above the system bars while the sheet draws behind them.
        processLegacyContainerInsets(insets.toWindowInsets());
        return WindowInsetsCompat.CONSUMED;
    }

    @Override
    public void onThemeColorsChanged() {
        super.onThemeColorsChanged();
        updateNavigationBarContrast();
    }

    private void updateNavigationBarContrast() {
        AndroidUtilities.setLightNavigationBar(this,
                AndroidUtilities.computePerceivedBrightness(getThemedColor(Theme.key_windowBackgroundGray)) >= .721f);
    }

    public InstallPluginBottomSheet(final BaseFragment fragment, final PluginsController.PluginValidationResult validationResult, final PluginInstallParams params) {
        super(fragment.getParentActivity(), fragment, new Params.Builder()
                .edgeToEdge(EdgeToEdge.V2)
                .stackFromEnd(true)
                .actionBarType(ActionBarType.FADING)
                .resourcesProvider(fragment.getResourceProvider())
                .build());
        Activity activity = fragment.getParentActivity();
        topPadding = 0.2f;
        setBackgroundColorKey(Theme.key_windowBackgroundGray);
        drawNavigationBar = true;
        drawDoubleNavigationBar = true;
        scrollNavBar = true;
        navBarColorKey = Theme.key_windowBackgroundGray;
        behindKeyboardColorKey = Theme.key_windowBackgroundGray;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            getWindow().setNavigationBarDividerColor(Color.TRANSPARENT);
        }
        updateNavigationBarContrast();
        showShadow = false;
        ThemeBind.backgroundColor(actionBar, Theme.key_windowBackgroundGray, resourcesProvider);
        actionBar.setCastShadows(false);
        setApplyBottomPadding(false);
        actionBarIgnoreTouchEvents = true;
        actionBar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        recyclerListView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        recyclerListView.setItemAnimator(null);
        recyclerListView.setClipToPadding(false);
        recyclerListView.setPadding(backgroundPaddingLeft, 0, backgroundPaddingLeft, 0);

        originalTitle = validationResult.plugin.getName();
        originalDescription = validationResult.plugin.getDescription();
        if (!TextUtils.isEmpty(originalTitle)) {
            translatableTexts.add(originalTitle);
        }
        if (!TextUtils.isEmpty(originalDescription)) {
            translatableTexts.add(originalDescription);
        }
        updateTitle();

        final Plugin existingPlugin = validationResult != null && validationResult.plugin != null ? PluginsController.getInstance().plugins.get(validationResult.plugin.getId()) : null;
        final boolean updating = existingPlugin != null;

        FrameLayout root = new FrameLayout(activity);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setClipChildren(false);
        content.setClipToPadding(false);
        root.addView(content, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        if (validationResult.plugin.getPack() != null && validationResult.plugin.getIndex() >= 0) {
            BackupImageView imageView = new BackupImageView(activity);
            imageView.setRoundRadius(AndroidUtilities.dp(12));
            imageView.getImageReceiver().setAutoRepeat(1);
            imageView.getImageReceiver().setAutoRepeatCount(1);
            content.addView(imageView, LayoutHelper.createLinear(78, 78, Gravity.CENTER_HORIZONTAL, 0, 28, 0, 0));
            MediaDataController.getInstance(UserConfig.selectedAccount).setPlaceholderImageByIndex(imageView, validationResult.plugin.getPack(), validationResult.plugin.getIndex(), "150_150");
        } else {
            ImageView imageView = new ImageView(activity);
            imageView.setScaleType(ImageView.ScaleType.CENTER);
            imageView.setImageResource(R.drawable.plugins_filled);
            imageView.setColorFilter(Theme.getColor(Theme.key_featuredStickers_buttonText, resourcesProvider));
            imageView.setBackground(Theme.createCircleDrawable(AndroidUtilities.dp(78), Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider)));
            content.addView(imageView, LayoutHelper.createLinear(78, 78, Gravity.CENTER_HORIZONTAL, 0, 28, 0, 0));
        }

        titleView = new TextView(activity);
        titleView.setGravity(Gravity.CENTER_HORIZONTAL);
        titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
        titleView.setTextSize(1, 18);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setText(validationResult.plugin.getName());
        content.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 40, 16, 40, 0));

        TextViewEffects subtitleView = new TextViewEffects(activity, resourcesProvider);
        subtitleView.setGravity(Gravity.CENTER_HORIZONTAL);
        subtitleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));
        subtitleView.setLinkTextColor(Theme.getColor(Theme.key_dialogTextLink, resourcesProvider));
        subtitleView.setTypeface(AndroidUtilities.regular());
        subtitleView.setTextSize(1, 14);
        SpannableStringBuilder subtitle = new SpannableStringBuilder(LocaleController.getString(R.string.PluginVersion)).append(" ");
        int strikeStart = subtitle.length();
        if (updating && existingPlugin != null) {
            subtitle.append(existingPlugin.getVersion()).append(" → ").append(validationResult.plugin.getVersion());
            subtitle.setSpan(new StrikethroughSpan(), strikeStart, strikeStart + existingPlugin.getVersion().length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        } else {
            subtitle.append(validationResult.plugin.getVersion());
        }
        subtitle.append(" • ").append(LocaleUtils.formatWithUsernames(validationResult.plugin.getAuthor(), fragment, new Runnable() {
            @Override
            public void run() {
                dismiss();
            }
        }));
        subtitleView.setText(subtitle);
        content.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 21, 4, 21, 0));

        final LinearLayout sourceBadge = new LinearLayout(activity);
        sourceBadge.setOrientation(LinearLayout.HORIZONTAL);
        sourceBadge.setGravity(Gravity.CENTER);
        final int sourceColor = Theme.getColor(params.trusted ? Theme.key_windowBackgroundWhiteGreenText : Theme.key_text_RedRegular, resourcesProvider);
        sourceBadge.setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(20), AndroidUtilities.multiplyAlphaComponent(sourceColor, 26f / 255f)));
        sourceBadge.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(6), AndroidUtilities.dp(16), AndroidUtilities.dp(6));
        ScaleStateListAnimator.apply(sourceBadge, 0.05f, 1.5f);
        ImageView sourceIcon = new ImageView(activity);
        sourceIcon.setImageResource(params.trusted ? R.drawable.msg2_policy : R.drawable.filled_unknown);
        sourceIcon.setColorFilter(sourceColor);
        sourceBadge.addView(sourceIcon, LayoutHelper.createLinear(14, 14, Gravity.CENTER_VERTICAL, 0, 0, 6, 0));
        TextView sourceText = new TextView(activity);
        sourceText.setTextColor(sourceColor);
        sourceText.setTypeface(AndroidUtilities.regular());
        sourceText.setTextSize(1, 13);
        sourceText.setText(LocaleController.getString(params.trusted ? R.string.PluginSourceTrusted : R.string.PluginSourceUnknown));
        sourceBadge.addView(sourceText, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL));
        sourceBadge.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSourceHint(sourceBadge, params.trusted);
            }
        });
        content.addView(sourceBadge, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 12, 0, 0));
        rows.add(root);

        descriptionView = new TextViewEffects(activity, resourcesProvider);
        descriptionView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
        descriptionView.setLinkTextColor(Theme.getColor(Theme.key_dialogTextLink, resourcesProvider));
        descriptionView.setTypeface(AndroidUtilities.regular());
        descriptionView.setTextSize(1, 15);
        descriptionView.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(14), AndroidUtilities.dp(16), AndroidUtilities.dp(12));
        descriptionView.setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(16), getThemedColor(Theme.key_windowBackgroundWhite)));
        if (!TextUtils.isEmpty(originalDescription)) {
            FrameLayout descriptionRow = new FrameLayout(activity);
            descriptionRow.addView(descriptionView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP, 8, 20, 8, 0));
            rows.add(descriptionRow);
            showDescription(originalDescription);
        }

        if (validationResult.plugin.getRequirements() != null && !validationResult.plugin.getRequirements().isEmpty()) {
            PluginRequirementsView requirementsView = new PluginRequirementsView(activity, resourcesProvider);
            requirementsView.setRequirements(validationResult.plugin.getRequirements());
            FrameLayout requirementsRow = new FrameLayout(activity);
            requirementsRow.addView(requirementsView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP, 16, 12, 16, 0));
            rows.add(requirementsRow);
        }

        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.VERTICAL);
        ThemeBind.backgroundColor(footer, Theme.key_windowBackgroundGray, resourcesProvider);
        ButtonWithCounterView installButton = new ButtonWithCounterView(activity, true, resourcesProvider);
        installButton.setRound();
        setDelegate(new BottomSheetDelegate() {
            @Override
            public boolean canDismiss() {
                return !installButton.isLoading();
            }
        });
        installButton.setText(LocaleController.getString(updating ? R.string.UpdatePlugin : R.string.InstallPlugin), false);
        installButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (installButton.isLoading()) {
                    return;
                }
                PluginsController.PluginsEngine engine = PluginsController.engines.get(PluginsConstants.PYTHON);
                if (!(engine instanceof PythonPluginsEngine)) {
                    return;
                }
                final boolean enableOnSuccess = enableAfterInstallation;
                final AtomicBoolean cancelled = new AtomicBoolean(false);
                final AlertDialog progressDialog = new AlertDialog.Builder(activity, resourcesProvider)
                        .setTitle(LocaleController.getString(updating ? R.string.UpdatePlugin : R.string.InstallPlugin))
                        .setMessage(LocaleController.getString(R.string.PluginDependencyPreparing))
                        .setNegativeButton(LocaleController.getString(R.string.Cancel), (dialog, which) -> cancelled.set(true))
                        .setOnCancelListener(dialog -> cancelled.set(true))
                        .create();
                progressDialog.setCanceledOnTouchOutside(false);
                installButton.setLoading(true);
                installButton.setSubText(LocaleController.getString(R.string.PluginDependencyPreparing), false);
                setAllowNestedScroll(false);
                setCanDismissWithTouchOutside(false);
                progressDialog.show();
                ((PythonPluginsEngine) engine).loadPluginFromFile(params.filePath, validationResult.plugin, new com.exteragram.messenger.plugins.pip.PipController.InstallerDelegate() {
                    @Override
                    public boolean isCancelled() {
                        return cancelled.get();
                    }

                    @Override
                    public void onProgress(String text) {
                        AndroidUtilities.runOnUIThread(() -> {
                            if (!TextUtils.isEmpty(text)) {
                                installButton.setSubText(text, false);
                                progressDialog.setMessage(text);
                            }
                        });
                    }
                }, enableOnSuccess, new Utilities.Callback<String>() {
                    @Override
                    public void run(final String error) {
                        AndroidUtilities.runOnUIThread(new Runnable() {
                            @Override
                            public void run() {
                                installButton.setLoading(false);
                                installButton.setSubText(null, true);
                                setAllowNestedScroll(true);
                                setCanDismissWithTouchOutside(true);
                                if (progressDialog.isShowing()) {
                                    progressDialog.dismiss();
                                }
                                if (error == null) {
                                    dismiss();
                                    if (!updating && enableOnSuccess && !ExteraConfig.pluginsSafeMode) {
                                        PluginsController.getInstance().setPluginEnabled(validationResult.plugin.getId(), true, new Utilities.Callback<String>() {
                                            @Override
                                            public void run(final String enableError) {
                                                AndroidUtilities.runOnUIThread(new Runnable() {
                                                    @Override
                                                    public void run() {
                                                        if (enableError == null) {
                                                            showSuccessBulletin(fragment, validationResult.plugin, updating);
                                                        } else {
                                                            BulletinFactory.of(fragment)
                                                                    .createSimpleBulletin(
                                                                            R.raw.error,
                                                                            LocaleController.formatString(R.string.PluginInstalledButFailedToEnable, validationResult.plugin.getName()),
                                                                            LocaleUtils.createCopySpan(fragment),
                                                                            new Runnable() {
                                                                                @Override
                                                                                public void run() {
                                                                                    if (AndroidUtilities.addToClipboard(enableError)) {
                                                                                        BulletinFactory.of(fragment).createCopyBulletin(LocaleController.getString(R.string.TextCopied)).show();
                                                                                    }
                                                                                }
                                                                            })
                                                                    .show();
                                                        }
                                                    }
                                                });
                                            }
                                        });
                                    } else {
                                        showSuccessBulletin(fragment, validationResult.plugin, updating);
                                    }
                                } else if (!PythonPluginsEngine.INSTALL_CANCELLED.equals(error)) {
                                    BulletinFactory.of(topBulletinContainer, resourcesProvider)
                                            .createSimpleBulletin(
                                                    R.raw.error,
                                                    LocaleController.formatString(R.string.PluginInstallError, validationResult.plugin.getName()),
                                                    LocaleUtils.createCopySpan(fragment),
                                                    new Runnable() {
                                                        @Override
                                                        public void run() {
                                                            if (AndroidUtilities.addToClipboard(error)) {
                                                                BulletinFactory.of(fragment).createCopyBulletin(LocaleController.getString(R.string.TextCopied)).show();
                                                            }
                                                                }
                                                    })
                                            .show();
                                }
                            }
                        });
                    }
                });
            }
        });
        footer.addView(installButton, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 12, 12, 12, 12));

        if (!validationResult.plugin.isEnabled() && !ExteraConfig.pluginsSafeMode) {
            final CheckBox2 checkBox = new CheckBox2(activity, 21, resourcesProvider);
            checkBox.setColor(Theme.key_radioBackgroundChecked, Theme.key_checkboxDisabled, Theme.key_checkboxCheck);
            checkBox.setDrawUnchecked(true);
            checkBox.setChecked(enableAfterInstallation, false);
            checkBox.setDrawBackgroundAsArc(10);
            TextView textView = new TextView(activity);
            textView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
            textView.setTextSize(1, 14);
            textView.setText(LocaleController.getString(R.string.EnableAfterInstallation));
            FrameLayout checkWrap = new FrameLayout(activity);
            checkWrap.addView(checkBox, LayoutHelper.createFrame(21, 21, Gravity.CENTER));
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(6), AndroidUtilities.dp(10), AndroidUtilities.dp(6));
            row.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector, resourcesProvider), 1, AndroidUtilities.dp(8)));
            ScaleStateListAnimator.apply(row, 0.05f, 1.2f);
            row.addView(checkWrap, LayoutHelper.createLinear(24, 24, Gravity.CENTER_VERTICAL, 0, 0, 6, 0));
            row.addView(textView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL));
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    checkBox.setChecked(!checkBox.isChecked(), true);
                    enableAfterInstallation = checkBox.isChecked();
                }
            });
            footer.addView(row, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 8));
        }
        footer.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int height = bottom - top;
            int previousHeight = recyclerListView.getPaddingBottom();
            if (previousHeight != height) {
                recyclerListView.setPadding(backgroundPaddingLeft, 0, backgroundPaddingLeft, height);
                if (previousHeight == 0 && height > 0) {
                    layoutManager.scrollToPositionWithOffset(0, 0, false);
                }
            }
        });
        containerView.addView(footer, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.BOTTOM, 6, 0, 6, 0));

        headerActions = new LinearLayout(activity);
        headerActions.setOrientation(LinearLayout.HORIZONTAL);
        headerActions.setPadding(AndroidUtilities.dp(2), AndroidUtilities.dp(2), AndroidUtilities.dp(2), AndroidUtilities.dp(2));
        headerActions.setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(22), getThemedColor(Theme.key_windowBackgroundWhite)));

        translateButton = new PluginTranslateButton(activity, resourcesProvider);
        translateButton.setTranslation(translation);
        styleHeaderButton(translateButton);
        translateButton.setOnClickListener(v -> toggleTranslation());
        translateButton.setFocusable(true);
        headerActions.addView(translateButton, LayoutHelper.createLinear(40, 40));

        ImageView openButton = new ImageView(activity);
        openButton.setScaleType(ImageView.ScaleType.CENTER);
        openButton.setImageDrawable(ContextCompat.getDrawable(activity, R.drawable.msg_openin));
        openButton.setColorFilter(getThemedColor(Theme.key_windowBackgroundWhiteGrayIcon));
        CharSequence openLabel = LocaleController.getString(R.string.OpenInExternalApp);
        openButton.setContentDescription(openLabel);
        styleHeaderButton(openButton);
        openButton.setOnClickListener(v -> openFile(params));
        headerActions.addView(openButton, LayoutHelper.createLinear(40, 40));
        root.addView(headerActions, LayoutHelper.createFrameRelatively(LayoutHelper.WRAP_CONTENT, 44, Gravity.END | Gravity.TOP, 0, 14, 12, 0));

        expandedTranslateButton = new PluginTranslateButton(activity, resourcesProvider);
        expandedTranslateButton.setTranslation(translation);
        expandedTranslateItem = actionBar.createMenu().addItem(TRANSLATE, 0, resourcesProvider);
        expandedTranslateItem.addView(expandedTranslateButton, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        actionBar.createMenu().addItem(OPEN_FILE, R.drawable.msg_openin, resourcesProvider).setContentDescription(openLabel);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    dismiss();
                } else if (id == OPEN_FILE) {
                    openFile(params);
                } else if (id == TRANSLATE) {
                    toggleTranslation();
                }
            }
        });
        translation.addListener(translationListener);
        translation.check(translatableTexts);
        updateTranslationActions();
        adapter.update(false);
        layoutManager.scrollToPositionWithOffset(0, 0);

        if (ExteraConfig.preferences != null && !ExteraConfig.preferences.getBoolean(params.trusted ? "trusted_source_hint" : "unknown_source_hint", false)) {
            AndroidUtilities.runOnUIThread(new Runnable() {
                @Override
                public void run() {
                    if (!isDismissed() && sourceBadge.isAttachedToWindow() && sourceBadge.isShown()) {
                        sourceBadge.performClick();
                        ExteraConfig.editor.putBoolean(params.trusted ? "trusted_source_hint" : "unknown_source_hint", true).apply();
                    }
                }
            }, 600L);
        }
    }

    @Override
    protected CharSequence getTitle() {
        return translation == null ? "" : translation.text(originalTitle);
    }

    @Override
    protected RecyclerListView.SelectionAdapter createAdapter(RecyclerListView listView) {
        BaseFragment fragment = getBaseFragment();
        adapter = new UniversalAdapter(listView, getContext(), fragment.getCurrentAccount(), fragment.getClassGuid(), true,
                (items, unused) -> {
                    if (rows != null) {
                        for (View row : rows) {
                            items.add(UItem.asCustom(row, LayoutHelper.WRAP_CONTENT));
                        }
                    }
                }, resourcesProvider);
        adapter.setApplyBackground(false);
        return adapter;
    }

    @Override
    protected void onPreDraw(Canvas canvas, int top, float progressToFullView) {
        if (headerActions == null) {
            return;
        }
        float alpha = 1f - Utilities.clamp(progressToFullView, 1f, 0f);
        headerActions.setAlpha(alpha);
        int visibility = alpha > 0f ? View.VISIBLE : View.INVISIBLE;
        if (headerActions.getVisibility() != visibility) {
            headerActions.setVisibility(visibility);
        }
        boolean headerActive = alpha > 0.5f;
        int accessibility = headerActive ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS;
        if (headerActions.getImportantForAccessibility() != accessibility) {
            headerActions.setImportantForAccessibility(accessibility);
            for (int i = 0; i < headerActions.getChildCount(); i++) {
                View button = headerActions.getChildAt(i);
                button.setEnabled(headerActive);
                button.setClickable(headerActive);
            }
            actionBarIgnoreTouchEvents = headerActive;
            actionBar.setImportantForAccessibility(headerActive ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        }
    }

    private void styleHeaderButton(View button) {
        button.setBackground(Theme.createSelectorDrawable(getThemedColor(Theme.key_dialogButtonSelector), 1, AndroidUtilities.dp(20)));
        ScaleStateListAnimator.apply(button, 0.15f, 1.5f);
    }

    private void openFile(PluginInstallParams params) {
        File file = new File(params.filePath);
        if (file.exists() && PluginFileViewer.getInstance().open(getBaseFragment(), file, file.getName())) {
            dismiss();
        }
    }

    private void toggleTranslation() {
        if (translation.isLoading() || translatableTexts.isEmpty()) {
            return;
        }
        if (translation.getEnabled()) {
            translation.setEnabled(false);
        } else {
            startingTranslation = true;
            try {
                translation.setEnabled(true);
                translation.check(translatableTexts);
            } finally {
                startingTranslation = false;
            }
            onTranslationChanged(false);
        }
    }

    private void onTranslationChanged(boolean failed) {
        if (isDismissed() || startingTranslation) {
            return;
        }
        if (failed) {
            translation.setEnabled(false);
            BulletinFactory.of(topBulletinContainer, resourcesProvider)
                    .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.TranslationFailedAlert1)).show();
        }
        if (!translation.isLoading()) {
            String title = translation.text(originalTitle);
            if (!TextUtils.equals(titleView.getText(), title)) {
                titleView.setText(title);
                updateTitleAnimated();
            }
            if (!TextUtils.isEmpty(originalDescription)) {
                showDescription(translation.text(originalDescription));
            }
        }
        updateTranslationActions();
    }

    private void showDescription(String text) {
        if (!TextUtils.equals(displayedDescription, text)) {
            displayedDescription = text;
            descriptionView.setText(LocaleUtils.fullyFormatText(text, getBaseFragment(), this::dismiss));
        }
    }

    private void updateTranslationActions() {
        translateButton.updateState();
        expandedTranslateButton.updateState();
        boolean visible = !translatableTexts.isEmpty() && translateButton.isEntryVisible();
        translateButton.setVisibility(visible ? View.VISIBLE : View.GONE);
        expandedTranslateItem.setVisibility(visible ? View.VISIBLE : View.GONE);
        CharSequence label = LocaleController.getString(translateButton.isLoading() ? R.string.Loading
                : translateButton.isResetState() ? R.string.PluginsSettingsShowOriginal : R.string.TranslateMessage);
        translateButton.setContentDescription(label);
        expandedTranslateItem.setContentDescription(label);
    }

    private void showSourceHint(final View anchor, boolean trusted) {
        if (container == null || getContext() == null) {
            return;
        }
        if (currentHint != null) {
            currentHint.hide();
            currentHint = null;
        }
        CharSequence text = AndroidUtilities.replaceTags(LocaleController.getString(trusted ? R.string.PluginSourceTrustedInfo : R.string.PluginSourceUnknownInfo));
        final HintView2 hintView = new HintView2(getContext(), 3)
                .setMultilineText(true)
                .setBgColor(Theme.getColor(Theme.key_undo_background, resourcesProvider))
                .setTextColor(Theme.getColor(Theme.key_undo_infoColor, resourcesProvider))
                .setText(text)
                .setTextAlign(Layout.Alignment.ALIGN_CENTER)
                .allowBlur(true)
                .setRounding(12.0f)
                .setRoundingWithCornerEffect(false);
        hintView.setMaxWidthPx(HintView2.cutInFancyHalf(text, hintView.getTextPaint()));
        container.addView(hintView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 100, Gravity.TOP | Gravity.FILL_HORIZONTAL, 32, 0, 32, 0));
        currentHint = hintView;
        container.post(new Runnable() {
            @Override
            public void run() {
                int[] anchorPosition = new int[2];
                anchor.getLocationInWindow(anchorPosition);
                int[] containerPosition = new int[2];
                container.getLocationInWindow(containerPosition);
                anchorPosition[0] -= containerPosition[0];
                anchorPosition[1] -= containerPosition[1];
                final float anchorCenterX = anchorPosition[0] + anchor.getMeasuredWidth() / 2.0f;
                final float hintCenterX = hintView.getLeft() + hintView.getMeasuredWidth() / 2.0f;
                hintView.setTranslationY(anchorPosition[1] - hintView.getMeasuredHeight() - AndroidUtilities.dp(6));
                hintView.setJointPx(0.5f, anchorCenterX - hintCenterX);
                hintView.setDuration(5500L);
                hintView.show();
            }
        });
    }

    private void showSuccessBulletin(final BaseFragment fragment, final Plugin plugin, final boolean updating) {
        final BulletinFactory bulletinFactory = BulletinFactory.of(fragment);
        final CharSequence text = LocaleController.formatString(updating ? R.string.PluginUpdated : R.string.PluginInstalled, plugin.getName());
        if (plugin.getPack() == null || plugin.getIndex() < 0) {
            bulletinFactory.createSimpleBulletin(R.raw.contact_check, text).show();
            return;
        }

        final AtomicBoolean shown = new AtomicBoolean(false);
        final Runnable fallback = new Runnable() {
            @Override
            public void run() {
                if (shown.getAndSet(true)) {
                    return;
                }
                bulletinFactory.createSimpleBulletin(R.raw.contact_check, text).show();
            }
        };
        AndroidUtilities.runOnUIThread(fallback, 300L);

        TLGen_InputStickerSet_inputStickerSetShortName inputStickerSet = new TLGen_InputStickerSet_inputStickerSetShortName();
        inputStickerSet.short_name = plugin.getPack();
        MediaDataController.getInstance(UserConfig.selectedAccount).getStickerSet(inputStickerSet, 0, false, new Utilities.Callback<TLRPC.TL_messages_stickerSet>() {
            @Override
            public void run(TLRPC.TL_messages_stickerSet set) {
                AndroidUtilities.runOnUIThread(new Runnable() {
                    @Override
                    public void run() {
                        if (shown.get()) {
                            return;
                        }
                        TLRPC.Document document = null;
                        if (set != null && set.documents != null && plugin.getIndex() >= 0 && plugin.getIndex() < set.documents.size()) {
                            document = set.documents.get(plugin.getIndex());
                        }
                        if (document == null || shown.getAndSet(true)) {
                            return;
                        }
                        AndroidUtilities.cancelRunOnUIThread(fallback);
                        bulletinFactory.createSimpleBulletin(document, text).show();
                    }
                });
            }
        });
    }

    @Override
    public void onDismissAnimationStart() {
        translation.removeListener(translationListener);
        hideSourceHint();
    }

    @Override
    protected void onSwipeStarts() {
        hideSourceHint();
    }

    private void hideSourceHint() {
        if (currentHint != null) {
            currentHint.hide();
            currentHint = null;
        }
    }

    public static class PluginInstallParams {
        public final String filePath;
        public final boolean trusted;

        public PluginInstallParams(String filePath, boolean trusted) {
            this.filePath = filePath;
            this.trusted = trusted;
        }

        public static PluginInstallParams of(MessageObject messageObject) {
            if (messageObject == null) {
                return null;
            }
            boolean trusted = false;
            if (messageObject.isForwarded()) {
                Long forwardedFromId = messageObject.getForwardedFromId();
                if (forwardedFromId != null) {
                    long sourceId = -forwardedFromId;
                    trusted = BadgesController.INSTANCE.isTrusted(sourceId);
                }
            } else if (messageObject.isFromChannel() && !messageObject.isFromChat()) {
                long sourceId = -messageObject.getDialogId();
                trusted = BadgesController.INSTANCE.isTrusted(sourceId);
            }
            return new PluginInstallParams(MessageHelper.getPathToMessage(messageObject), trusted);
        }
    }
}

