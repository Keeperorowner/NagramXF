package com.exteragram.messenger.ai.ui.activities;

import android.content.Context;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.exteragram.messenger.ai.AiConfig;
import com.exteragram.messenger.ai.AiController;
import com.exteragram.messenger.ai.AiSearchKeyStore;
import com.exteragram.messenger.ai.network.WebSearchClient;
import com.exteragram.messenger.preferences.BasePreferencesActivity;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.browser.Browser;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.net.MalformedURLException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Locale;

import tw.nekomimi.nekogram.config.ConfigItem;
import tw.nekomimi.nekogram.settings.NekoTranslatorSettingsActivity;
import xyz.nextalone.nagram.NaConfig;

/** AI chat settings: services, roles, history and the generation options. */
public class AiPreferencesActivity extends BasePreferencesActivity {

    private static final int ENDPOINT = 1;
    private static final int ROLE = 2;
    private static final int HISTORY = 3;
    private static final int SHARED_PROVIDER = 4;
    private static final int REPLACE_TELEGRAM_EDITOR = 6;
    private static final int REPLACE_TELEGRAM_SUMMARIES = 7;
    private static final int RESPONSE_STREAMING = 8;
    private static final int SHOW_RESPONSE_ONLY = 9;
    private static final int INSERT_AS_QUOTE = 10;
    private static final int TEMPERATURE = 11;
    private static final int WEB_SEARCH_ENABLED = 12;
    private static final int SEARCH_PROVIDER = 13;
    private static final int SEARCH_KEY = 14;

    private static final int[] SEARCH_PROVIDER_NAMES = {
            R.string.AIChatSearchProviderExa,
            R.string.AIChatSearchProviderTavily,
            R.string.AIChatSearchProviderFirecrawl,
            R.string.AIChatSearchProviderKeenable,
            R.string.AIChatSearchProviderParallel
    };

    private static final String[] SEARCH_KEY_URLS = {
            "https://dashboard.exa.ai/api-keys",
            "https://app.tavily.com/home",
            "https://www.firecrawl.dev/app/api-keys",
            "https://keenable.ai",
            "https://platform.parallel.ai"
    };

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public String getTitle() {
        return LocaleController.getString(R.string.AIChat);
    }

    @Override
    public View createView(Context context) {
        View view = super.createView(context);
        // the large title scrolls away: the header shows it only once the top view is out of sight
        setHeaderTitle(null);
        listView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(RecyclerView recyclerView, int dx, int dy) {
                updateHeaderTitle();
            }
        });
        updateHeaderTitle();
        return view;
    }

    private void setHeaderTitle(CharSequence title) {
        if (simpleActionBar != null) {
            simpleActionBar.setTitle(title);
        } else if (actionBar != null) {
            actionBar.setTitle(title);
        }
    }

    private void updateHeaderTitle() {
        if (listView == null) {
            return;
        }
        boolean topVisible = listView.layoutManager.findFirstVisibleItemPosition() <= 0;
        setHeaderTitle(topVisible ? null : getTitle());
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(UItem.asTopView(getTitle(), LocaleController.getString(R.string.AIChatInfo2), "exteraGramPlaceholders", "🤖"));
        items.add(UItem.asShadow(null));
        items.add(UItem.asHeader(LocaleController.getString(R.string.General)));
        items.add(UItem.asSettingsCell(ENDPOINT, R.drawable.msg_language, LocaleController.getString(R.string.AIChatServices), getEndpointValue()));
        items.add(UItem.asSettingsCell(ROLE, R.drawable.msg_openprofile, LocaleController.getString(R.string.AIChatRoles), AiConfig.getSelectedRole()));
        items.add(UItem.asSettingsCell(HISTORY, R.drawable.msg_discuss, LocaleController.getString(R.string.AIChatMessageHistory), getHistoryValue()));
        items.add(UItem.asShadow(LocaleController.getString(R.string.AIChatHistoryInfo)));

        items.add(UItem.asCheck(SHARED_PROVIDER, LocaleController.getString(R.string.AIChatUseLlmProvider), R.drawable.magic_stick).setChecked(AiConfig.useLlmProviderConfig.Bool()));
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.AIReplaceTelegram)));
        items.add(UItem.asCheck(REPLACE_TELEGRAM_EDITOR, LocaleController.getString(R.string.AIFeaturesEditor), LocaleController.getString(R.string.AIReplaceTelegramEditorInfo)).setChecked(NaConfig.INSTANCE.getReplaceTelegramAiEditor().Bool()));
        UItem summaries = UItem.asCheck(REPLACE_TELEGRAM_SUMMARIES, LocaleController.getString(R.string.AIFeaturesSummaries), LocaleController.getString(R.string.AIReplaceTelegramSummariesInfo)).setChecked(NaConfig.INSTANCE.getReplaceTelegramAiSummaries().Bool());
        summaries.hideDivider = true;
        items.add(summaries);
        items.add(UItem.asShadow(LocaleController.getString(R.string.AIReplaceTelegramInfo)));

        items.add(UItem.asHeader(LocaleController.getString(R.string.AIGeneration)));
        items.add(UItem.asCheck(RESPONSE_STREAMING, LocaleController.getString(R.string.AIChatResponseStreaming), LocaleController.getString(R.string.AIChatResponseStreamingInfo)).setChecked(AiConfig.responseStreamingConfig.Bool()));
        items.add(UItem.asCheck(SHOW_RESPONSE_ONLY, LocaleController.getString(R.string.AIChatShowResponseOnly), null).setChecked(AiConfig.showResponseOnlyConfig.Bool()));
        UItem quote = UItem.asCheck(INSERT_AS_QUOTE, LocaleController.getString(R.string.AIChatInsertAsQuote), null).setChecked(AiConfig.insertAsQuoteConfig.Bool());
        quote.hideDivider = true;
        items.add(quote);
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.AIChatWebSearch)));
        boolean webSearchEnabled = AiConfig.webSearchConfig.Bool();
        UItem webSearchToggle = UItem.asCheck(WEB_SEARCH_ENABLED, LocaleController.getString(R.string.AIChatWebSearch)).setChecked(webSearchEnabled);
        if (!webSearchEnabled) {
            webSearchToggle.hideDivider = true;
        }
        items.add(webSearchToggle);
        if (webSearchEnabled) {
            int searchProvider = getSearchProvider();
            String providerName = getSearchProviderName(searchProvider);
            items.add(UItem.asSettingsCell(SEARCH_PROVIDER, LocaleController.getString(R.string.AIChatSearchProvider), providerName));
            UItem searchKey = UItem.asSettingsCell(SEARCH_KEY, LocaleController.formatString(R.string.AIChatSearchApiKey, providerName),
                    LocaleController.getString(AiSearchKeyStore.isConfigured(getContext(), searchProvider) ? R.string.AIChatSearchApiKeyConfigured : R.string.AIChatSearchApiKeyKeyless));
            searchKey.hideDivider = true;
            items.add(searchKey);
        }
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.AIChatTemperature)));
        UItem temperature = UItem.asIntSlideView(1, 0, AiConfig.temperatureConfig.Int(), 20, this::formatTemperature, value -> {
            AiConfig.temperatureConfig.setConfigInt(value);
            AiConfig.syncFields();
        });
        temperature.id = TEMPERATURE;
        temperature.hideDivider = true;
        items.add(temperature);
        items.add(UItem.asShadow(LocaleController.getString(R.string.AIChatTemperatureInfo)));
    }

    private CharSequence formatTemperature(int value) {
        return String.format(Locale.US, "%.1f", value / 10.0f);
    }

    private CharSequence getHistoryValue() {
        if (!AiConfig.saveHistoryConfig.Bool()) {
            return LocaleController.getString(R.string.BlurOff);
        }
        int size = AiConfig.getConversationHistory().size();
        return size == 0 ? LocaleController.getString(R.string.BlockedEmpty) : LocaleController.formatPluralString("messages", size);
    }

    private String getEndpointValue() {
        try {
            String host = new URL(AiController.getInstance().getSelected().getUrl()).getHost();
            if (!TextUtils.isEmpty(host) && AiController.canUseAI()) {
                return "generativelanguage.googleapis.com".equalsIgnoreCase(host) ? "Gemini" : host;
            }
            return LocaleController.getString(R.string.BlockedEmpty);
        } catch (MalformedURLException e) {
            return LocaleController.getString(R.string.BlockedEmpty);
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        switch (item.id) {
            case ENDPOINT:
                presentFragment(AiConfig.useLlmProvider ? new NekoTranslatorSettingsActivity() : new ServicesActivity());
                return;
            case ROLE:
                presentFragment(new RolesActivity());
                return;
            case HISTORY:
                presentFragment(new AiHistoryActivity());
                return;
            case SHARED_PROVIDER: {
                AiConfig.useLlmProviderConfig.toggleConfigBool();
                AiConfig.syncFields();
                // the two providers keep separate histories
                AiConfig.clearConversationHistory();
                refreshRows();
                return;
            }
            case REPLACE_TELEGRAM_EDITOR:
                toggle(NaConfig.INSTANCE.getReplaceTelegramAiEditor());
                return;
            case REPLACE_TELEGRAM_SUMMARIES:
                toggle(NaConfig.INSTANCE.getReplaceTelegramAiSummaries());
                return;
            case RESPONSE_STREAMING:
                toggle(AiConfig.responseStreamingConfig);
                return;
            case SHOW_RESPONSE_ONLY:
                toggle(AiConfig.showResponseOnlyConfig);
                return;
            case INSERT_AS_QUOTE:
                toggle(AiConfig.insertAsQuoteConfig);
                return;
            case WEB_SEARCH_ENABLED:
                toggle(AiConfig.webSearchConfig);
                return;
            case SEARCH_PROVIDER:
                selectSearchProvider(view);
                return;
            case SEARCH_KEY:
                editSearchKey();
                return;
            default:
                break;
        }
    }

    private int getSearchProvider() {
        int provider = AiConfig.searchProviderConfig.Int();
        return WebSearchClient.isKnownProvider(provider) ? provider : WebSearchClient.PROVIDER_EXA;
    }

    private String getSearchProviderName(int provider) {
        return LocaleController.getString(SEARCH_PROVIDER_NAMES[provider]);
    }

    private void selectSearchProvider(View view) {
        Context context = getParentActivity();
        if (context == null) return;
        CharSequence[] names = new CharSequence[SEARCH_PROVIDER_NAMES.length];
        for (int i = 0; i < names.length; i++) {
            names[i] = LocaleController.getString(SEARCH_PROVIDER_NAMES[i]);
        }
        int current = getSearchProvider();
        AlertDialog.Builder builder = new AlertDialog.Builder(context, getResourceProvider())
                .setTitle(LocaleController.getString(R.string.AIChatSearchProvider))
                .setItems(names, (dialog, which) -> {
                    if (which != current) {
                        AiConfig.searchProviderConfig.setConfigInt(which);
                        AiConfig.syncFields();
                        refreshRows();
                    }
                    dialog.dismiss();
                })
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        showDialog(builder.create());
    }

    private void editSearchKey() {
        Context context = getParentActivity();
        if (context == null) return;
        final int provider = getSearchProvider();
        String providerName = getSearchProviderName(provider);
        EditTextBoldCursor input = new EditTextBoldCursor(context);
        input.setSingleLine(true);
        input.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 18);
        input.setTextColor(getThemedColor(Theme.key_dialogTextBlack));
        input.setHintTextColor(getThemedColor(Theme.key_dialogTextHint));
        input.setCursorColor(getThemedColor(Theme.key_windowBackgroundWhiteBlackText));
        input.setCursorSize(AndroidUtilities.dp(20));
        input.setCursorWidth(1.5f);
        input.setHandlesColor(getThemedColor(Theme.key_chat_TextSelectionCursor));
        input.setFocusable(true);
        input.setBackground(null);
        input.setLineColors(
                getThemedColor(Theme.key_windowBackgroundWhiteInputField),
                getThemedColor(Theme.key_windowBackgroundWhiteInputFieldActivated),
                getThemedColor(Theme.key_text_RedRegular));
        input.setPadding(0, 0, 0, AndroidUtilities.dp(6));
        input.setHint(LocaleController.formatString(R.string.AIChatSearchApiKey, providerName));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(256)});
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        try {
            String existing = AiSearchKeyStore.read(context, provider);
            if (!TextUtils.isEmpty(existing)) {
                input.setText(existing);
                input.setSelection(existing.length());
            }
        } catch (Exception ignored) {
        }
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(input, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 8, 24, 4));
        final AlertDialog[] dialogRef = new AlertDialog[1];
        TextView notice = new TextView(context);
        notice.setTextSize(13);
        notice.setTextColor(getThemedColor(Theme.key_dialogTextGray2));
        notice.setLinkTextColor(getThemedColor(Theme.key_dialogTextLink));
        notice.setMovementMethod(new AndroidUtilities.LinkMovementMethodMy());
        notice.setGravity(android.view.Gravity.START);
        notice.setLineSpacing(AndroidUtilities.dp(2), 1f);
        notice.setText(AndroidUtilities.replaceSingleTag(
                LocaleController.formatString(R.string.AIChatSearchApiKeyInfo, providerName)
                        + "\n**" + LocaleController.getString(R.string.HowToObtain) + "**",
                -1, AndroidUtilities.REPLACING_TAG_TYPE_LINKBOLD,
                () -> {
                    if (dialogRef[0] != null) {
                        dialogRef[0].dismiss();
                    }
                    Browser.openUrl(context, SEARCH_KEY_URLS[provider]);
                }, getResourceProvider()));
        notice.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(4), AndroidUtilities.dp(24), 0);
        content.addView(notice, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        AlertDialog.Builder builder = new AlertDialog.Builder(context, getResourceProvider())
                .setTitle(LocaleController.formatString(R.string.AIChatSearchApiKey, providerName))
                .setView(content)
                .setNegativeButton(LocaleController.getString(R.string.Cancel), (dialog, which) -> dialog.dismiss())
                .setPositiveButton(LocaleController.getString(R.string.Done), (dialog, which) -> {
                    String key = input.getText().toString().trim();
                    if (key.isEmpty()) {
                        if (AiSearchKeyStore.isConfigured(context, provider)) {
                            updateSearchKey(context, provider, null, dialog::dismiss);
                        } else {
                            dialog.dismiss();
                        }
                    } else if (AiSearchKeyStore.isValid(key)) {
                        updateSearchKey(context, provider, key, dialog::dismiss);
                    } else {
                        input.setError(LocaleController.getString(R.string.AIChatSearchKeyInvalidInput));
                    }
                });
        if (AiSearchKeyStore.isConfigured(context, provider)) {
            builder.setNeutralButton(LocaleController.getString(R.string.Remove), (dialog, which) -> updateSearchKey(context, provider, null, dialog::dismiss));
        }
        AlertDialog dialog = builder.create();
        dialogRef[0] = dialog;
        dialog.setDismissDialogByButtons(false);
        dialog.setFocusable(true);
        dialog.setOnShowListener(d -> {
            input.requestFocus();
            AndroidUtilities.showKeyboard(input);
        });
        showDialog(dialog);
    }

    private void updateSearchKey(Context context, int provider, String key, Runnable dismiss) {
        try {
            if (key == null) {
                AiSearchKeyStore.clear(context, provider);
            } else {
                AiSearchKeyStore.save(context, provider, key);
            }
            dismiss.run();
            refreshRows();
        } catch (Exception ignored) {
            // Keep the dialog open so a failed write never discards the typed key.
            BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.ErrorOccurred)).show();
        }
    }

    private void toggle(ConfigItem config) {
        config.toggleConfigBool();
        AiConfig.syncFields();
        // Keep the previous row state intact so the adapter diff can detect the change.
        refreshRows();
    }

    private void refreshRows() {
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        AiConfig.syncFields();
        refreshRows();
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }

    @Override
    public void onInsets(int left, int top, int right, int bottom) {
        if (listView != null) {
            listView.setClipToPadding(false);
            if (!useSimpleActionBar()) {
                listView.setPadding(left, 0, right, bottom);
            }
        }
    }
}
