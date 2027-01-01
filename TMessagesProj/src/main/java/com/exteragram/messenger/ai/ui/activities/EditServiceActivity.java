package com.exteragram.messenger.ai.ui.activities;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Rect;
import android.net.Uri;
import android.text.TextUtils;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.view.WindowInsetsCompat;

import com.exteragram.messenger.ai.AiConfig;
import com.exteragram.messenger.ai.AiController;
import com.exteragram.messenger.ai.data.Service;
import com.exteragram.messenger.ai.data.Suggestions;
import com.exteragram.messenger.ai.network.Client;
import com.exteragram.messenger.ai.network.GenerationCallback;
import com.exteragram.messenger.ai.network.NativeChatClient;
import com.exteragram.messenger.preferences.BasePreferencesActivity;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BotWebViewVibrationEffect;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.EditTextCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

import tw.nekomimi.nekogram.llm.net.OpenAICompatClient;

/**
 * Creates or edits an AI service endpoint using provider presets, inline fields, clipboard
 * detection, independent connection checks, verification on save, and model fetching.
 */
public class EditServiceActivity extends BasePreferencesActivity {

    private static final int URL_MAX_LENGTH = 128;
    private static final int MODEL_MAX_LENGTH = 64;

    private static final int ID_PRESET_GEMINI = 1;
    private static final int ID_PRESET_OPENAI = 2;
    private static final int ID_PRESET_OPENROUTER = 3;
    private static final int ID_PRESET_PERPLEXITY = 4;
    private static final int ID_PRESET_CUSTOM = 5;
    private static final int ID_PROTOCOL = 6;
    private static final int ID_REASONING = 7;
    private static final int ID_PASTE = 8;
    private static final int ID_FETCH_MODELS = 9;
    private static final int ID_SAVE = 10;
    private static final int ID_DELETE = 11;
    private static final int ID_TEST_CONNECTION = 12;

    private static final Pattern WHITESPACE_PATTERN = Pattern.compile(".*\\s+.*");
    private static final Pattern API_KEY_PATTERN = Pattern.compile("[A-Za-z0-9_.\\-]+");

    private static final ServicePreset[] SERVICE_PRESETS = {
            new ServicePreset("Gemini", "https://generativelanguage.googleapis.com/v1beta", "gemini-2.5-flash", Service.PROTOCOL_GEMINI),
            new ServicePreset("OpenAI", "https://api.openai.com/v1", "gpt-4o", Service.PROTOCOL_OPENAI),
            new ServicePreset("OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o", Service.PROTOCOL_OPENAI),
            new ServicePreset("Perplexity", "https://api.perplexity.ai", "sonar", Service.PROTOCOL_OPENAI),
            new ServicePreset(null, null, null, Service.PROTOCOL_OPENAI)
    };

    private static final int[] PRESET_IDS = {
            ID_PRESET_GEMINI,
            ID_PRESET_OPENAI,
            ID_PRESET_OPENROUTER,
            ID_PRESET_PERPLEXITY,
            ID_PRESET_CUSTOM
    };

    private final Service currentService;
    private final Integer requestedPreset;

    private ClipboardManager clipboardManager;
    private final ClipboardManager.OnPrimaryClipChangedListener clipChangedListener = () -> updateClipboardState(true);

    private EditTextCell urlCell;
    private EditTextCell modelCell;
    private EditTextCell keyCell;

    private String initialUrl;
    private String initialModel;
    private String initialKey;
    private int initialProtocol;
    private boolean initialReasoningEnabled;

    private int selectedPresetIndex;
    private boolean forceCustomPreset;
    private int selectedProtocol;
    private boolean reasoningEnabled;
    private boolean hasChanges;
    private boolean updatingFields;

    private ParsedServiceInput pasteInput;
    private String pasteString;

    private int keyboardInset;
    private int shiftDp = -4;

    private ConnectionTest activeTest;

    public EditServiceActivity() {
        this((Service) null);
    }

    public EditServiceActivity(int presetIndex) {
        this.currentService = null;
        this.requestedPreset = presetIndex;
    }

    public EditServiceActivity(Service service) {
        this.currentService = service;
        this.requestedPreset = null;
    }

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    protected CharSequence getTitle() {
        return LocaleController.getString(currentService != null ? R.string.AIChatEditService : R.string.AIChatNewService);
    }

    @Override
    public WindowInsetsCompat onInsetsInternal(@NonNull View view, @NonNull WindowInsetsCompat windowInsets) {
        int imeBottom = windowInsets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
        int sysBottom = windowInsets.getInsets(
                WindowInsetsCompat.Type.navigationBars() | WindowInsetsCompat.Type.statusBars()).bottom;
        keyboardInset = Math.max(0, imeBottom - sysBottom);
        return super.onInsetsInternal(view, windowInsets);
    }

    @Override
    public void onInsets(int left, int top, int right, int bottom) {
        super.onInsets(left, top, right, bottom + keyboardInset);
        if (keyboardInset > 0 && listView != null) {
            listView.post(() -> {
                if (listView == null) return;
                View focused = listView.findFocus();
                if (focused != null) {
                    focused.requestRectangleOnScreen(new Rect(0, 0, focused.getWidth(), focused.getHeight()), false);
                }
            });
        }
    }

    @Override
    public View createView(Context context) {
        cancelTesting();
        Object svc = context.getSystemService(Context.CLIPBOARD_SERVICE);
        clipboardManager = svc instanceof ClipboardManager ? (ClipboardManager) svc : null;
        createFields(context);
        initializeState();
        updateClipboardState(context, false);
        return super.createView(context);
    }

    @Override
    public void onResume() {
        super.onResume();
        if (clipboardManager != null) {
            clipboardManager.removePrimaryClipChangedListener(clipChangedListener);
            clipboardManager.addPrimaryClipChangedListener(clipChangedListener);
        }
        updateClipboardState(true);
        if (!MessagesController.getGlobalMainSettings().getBoolean("view_animations", true) && keyCell != null) {
            keyCell.editText.requestFocus();
            AndroidUtilities.showKeyboard(keyCell.editText);
        }
    }

    @Override
    public void onPause() {
        cancelTesting();
        if (clipboardManager != null) {
            clipboardManager.removePrimaryClipChangedListener(clipChangedListener);
        }
        super.onPause();
    }

    @Override
    public void onFragmentDestroy() {
        cancelTesting();
        super.onFragmentDestroy();
    }

    @Override
    public void onTransitionAnimationEnd(boolean isOpen, boolean backward) {
        if (isOpen && keyCell != null) {
            keyCell.editText.requestFocus();
            AndroidUtilities.showKeyboard(keyCell.editText);
        }
    }

    private void createFields(Context context) {
        urlCell = new EditTextCell(context, LocaleController.getString(R.string.AIChatServiceURL), false, false, URL_MAX_LENGTH, resourceProvider) {
            @Override
            protected void onTextChanged(CharSequence newText) {
                updateFormState();
            }
        };
        urlCell.setShowLimitWhenEmpty(true);
        urlCell.setShowLimitWhenNear(URL_MAX_LENGTH);
        urlCell.editText.setInputType(524305);
        urlCell.editText.setRawInputType(524305);
        urlCell.editText.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_ACTION_NEXT);
        urlCell.editText.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_NEXT || actionId == EditorInfo.IME_ACTION_DONE) {
                if (modelCell != null) {
                    modelCell.editText.requestFocus();
                    AndroidUtilities.showKeyboard(modelCell.editText);
                }
                return true;
            }
            return false;
        });

        modelCell = new EditTextCell(context, LocaleController.getString(R.string.AIChatServiceModel), false, false, MODEL_MAX_LENGTH, resourceProvider) {
            @Override
            protected void onTextChanged(CharSequence newText) {
                updateFormState();
            }
        };
        modelCell.setShowLimitWhenEmpty(true);
        modelCell.setShowLimitWhenNear(MODEL_MAX_LENGTH);
        modelCell.editText.setInputType(524289);
        modelCell.editText.setRawInputType(524289);
        modelCell.editText.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_ACTION_NEXT);
        modelCell.editText.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_NEXT || actionId == EditorInfo.IME_ACTION_DONE) {
                if (keyCell != null) {
                    keyCell.editText.requestFocus();
                    AndroidUtilities.showKeyboard(keyCell.editText);
                }
                return true;
            }
            return false;
        });

        keyCell = new EditTextCell(context, LocaleController.getString(R.string.AIChatServiceKey), false, false, -1, resourceProvider) {
            @Override
            protected void onTextChanged(CharSequence newText) {
                updateFormState();
            }
        };
        keyCell.editText.setInputType(524433);
        keyCell.editText.setRawInputType(524433);
        keyCell.editText.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_ACTION_DONE);
        keyCell.editText.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                saveConfig();
                return true;
            }
            return false;
        });
    }

    private void initializeState() {
        if (currentService != null) {
            initialUrl = safeString(currentService.getUrl());
            initialModel = safeString(currentService.getModel());
            initialKey = safeString(currentService.getKey());
            initialProtocol = currentService.getProtocol();
            initialReasoningEnabled = currentService.isReasoningEnabled();
        } else {
            int presetIdx = (requestedPreset != null && requestedPreset >= 0 && requestedPreset < SERVICE_PRESETS.length)
                    ? requestedPreset : 0;
            ServicePreset preset = SERVICE_PRESETS[presetIdx];
            initialUrl = safeString(preset.url);
            initialModel = safeString(preset.model);
            initialKey = "";
            initialProtocol = preset.protocol;
            initialReasoningEnabled = false;
        }
        selectedProtocol = initialProtocol;
        reasoningEnabled = initialReasoningEnabled;

        updatingFields = true;
        urlCell.setText(initialUrl);
        modelCell.setText(initialModel);
        keyCell.setText(initialKey);
        updatingFields = false;

        hasChanges = false;
        selectedPresetIndex = findPresetIndex(initialUrl, initialModel);
        forceCustomPreset = (requestedPreset != null && requestedPreset == getCustomPresetIndex())
                || selectedPresetIndex == getCustomPresetIndex();
        if (forceCustomPreset) {
            selectedPresetIndex = getCustomPresetIndex();
        }
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        boolean isTesting = activeTest != null;
        items.add(UItem.asHeader(LocaleController.getString(R.string.AIChatProvider)));
        for (int i = 0; i < SERVICE_PRESETS.length; i++) {
            items.add(UItem.asRadio(PRESET_IDS[i], getPresetTitle(i))
                    .setChecked(i == selectedPresetIndex)
                    .setEnabled(!isTesting));
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.AIChatProviderInfo)));

        items.add(UItem.asHeader(LocaleController.getString(R.string.AIChatServiceInfo)));
        items.add(UItem.asCustom(urlCell));
        items.add(UItem.asCustom(modelCell));
        items.add(UItem.asCustom(keyCell));
        items.add(UItem.asButton(ID_PROTOCOL, LocaleController.getString(R.string.AIChatProtocol), getProtocolName(selectedProtocol))
                .setEnabled(!isTesting));
        items.add(UItem.asCheck(
                ID_REASONING,
                LocaleController.getString(R.string.AIChatReasoning),
                LocaleController.getString(R.string.AIChatReasoningInfo),
                true
        ).setChecked(reasoningEnabled).setEnabled(!isTesting));
        items.add(UItem.asShadow(null));

        boolean hasActionRows = false;
        if (pasteInput != null) {
            items.add(UItem.asButton(
                    ID_PASTE,
                    R.drawable.msg_copy,
                    LocaleController.getString(pasteInput.hasServiceFields() ? R.string.AIChatPasteService : R.string.AIChatPasteKey)
            ).accent().setEnabled(!isTesting));
            hasActionRows = true;
        }
        items.add(UItem.asButton(
                ID_FETCH_MODELS,
                R.drawable.msg_list,
                LocaleController.getString(R.string.AIChatFetchModels)
        ).accent().setEnabled(!isTesting));
        items.add(UItem.asButton(
                ID_TEST_CONNECTION,
                R.drawable.msg_speed,
                LocaleController.getString(R.string.AIChatTestConnection)
        ).accent().setEnabled(!isTesting));
        hasActionRows = true;

        if (hasChanges) {
            items.add(UItem.asButton(
                    ID_SAVE,
                    R.drawable.ic_ab_done,
                    LocaleController.getString(R.string.AIChatTestAndSave)
            ).accent().setEnabled(!isTesting));
        }
        if (currentService != null) {
            items.add(UItem.asButton(
                    ID_DELETE,
                    R.drawable.msg_delete,
                    LocaleController.getString(R.string.Delete)
            ).red().setEnabled(!isTesting));
        }
        if (hasActionRows) {
            items.add(UItem.asShadow(null));
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (activeTest != null) {
            return;
        }
        switch (item.id) {
            case ID_PRESET_GEMINI:
                applyPreset(0);
                break;
            case ID_PRESET_OPENAI:
                applyPreset(1);
                break;
            case ID_PRESET_OPENROUTER:
                applyPreset(2);
                break;
            case ID_PRESET_PERPLEXITY:
                applyPreset(3);
                break;
            case ID_PRESET_CUSTOM:
                applyPreset(4);
                break;
            case ID_PROTOCOL:
                showProtocolPicker();
                break;
            case ID_REASONING:
                reasoningEnabled = !reasoningEnabled;
                updateFormState();
                if (listView != null && listView.adapter != null) {
                    listView.adapter.update(true);
                }
                break;
            case ID_PASTE: {
                ParsedServiceInput input = pasteInput != null ? pasteInput : parseServiceInput(pasteString);
                if (input != null) {
                    applyParsedServiceInput(input);
                }
                break;
            }
            case ID_FETCH_MODELS:
                fetchModels();
                break;
            case ID_TEST_CONNECTION:
                if (canTest() && validateFields()) {
                    startTest(serviceFromFields(), false);
                }
                break;
            case ID_SAVE:
                saveConfig();
                break;
            case ID_DELETE:
                confirmDeleteService();
                break;
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }

    private void updateFormState() {
        if (updatingFields || !hasFields()) {
            return;
        }
        cancelTesting();
        boolean oldHasChanges = hasChanges;
        int oldPreset = selectedPresetIndex;
        boolean oldHasPaste = pasteInput != null;
        boolean oldPasteFields = pasteInput != null && pasteInput.hasServiceFields();

        String currentUrl = getFieldText(urlCell);
        String currentModel = getFieldText(modelCell);
        String currentKey = getFieldText(keyCell);

        hasChanges = !TextUtils.equals(currentUrl, safeString(initialUrl))
                || !TextUtils.equals(currentModel, safeString(initialModel))
                || !TextUtils.equals(currentKey, safeString(initialKey))
                || selectedProtocol != initialProtocol
                || reasoningEnabled != initialReasoningEnabled;

        int detected = findPresetIndex(currentUrl, currentModel);
        selectedPresetIndex = forceCustomPreset ? getCustomPresetIndex() : detected;

        updateClipboardState(false);

        boolean newHasPaste = pasteInput != null;
        boolean newPasteFields = pasteInput != null && pasteInput.hasServiceFields();

        if (fragmentView != null && listView != null && listView.adapter != null) {
            if (oldHasChanges != hasChanges
                    || oldPreset != selectedPresetIndex
                    || oldHasPaste != newHasPaste
                    || oldPasteFields != newPasteFields) {
                listView.adapter.update(true);
            }
        }
    }

    private void setActiveTest(ConnectionTest test) {
        activeTest = test;
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    private void applyPreset(int index) {
        if (index < 0 || index >= SERVICE_PRESETS.length || !hasFields()) {
            return;
        }
        ServicePreset preset = SERVICE_PRESETS[index];
        selectedProtocol = preset.protocol;
        if (preset.url == null || preset.model == null) {
            forceCustomPreset = true;
            updatingFields = true;
            urlCell.setText("");
            modelCell.setText("");
            updatingFields = false;
            updateFormState();
            if (listView != null && listView.adapter != null) {
                listView.adapter.update(true);
            }
            urlCell.editText.requestFocus();
            AndroidUtilities.showKeyboard(urlCell.editText);
            return;
        }
        forceCustomPreset = false;
        updatingFields = true;
        urlCell.setText(preset.url);
        modelCell.setText(preset.model);
        updatingFields = false;
        updateFormState();
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
        keyCell.editText.requestFocus();
        AndroidUtilities.showKeyboard(keyCell.editText);
    }

    private String getPresetTitle(int index) {
        String name = SERVICE_PRESETS[index].name;
        return name == null ? LocaleController.getString(R.string.LlmProviderCustom) : name;
    }

    private int findPresetIndex(String url, String model) {
        String normalizedUrl = trimTrailingSlashes(url);
        if ("https://generativelanguage.googleapis.com/v1beta/openai".equals(normalizedUrl)) {
            return 0;
        }
        int last = SERVICE_PRESETS.length - 1;
        for (int i = 0; i < last; i++) {
            if (TextUtils.equals(normalizedUrl, SERVICE_PRESETS[i].url)) {
                return i;
            }
        }
        return getCustomPresetIndex();
    }

    private int getCustomPresetIndex() {
        return SERVICE_PRESETS.length - 1;
    }

    private String getProtocolName(int protocol) {
        switch (protocol) {
            case Service.PROTOCOL_CLAUDE:
                return LocaleController.getString(R.string.AIChatProtocolAnthropic);
            case Service.PROTOCOL_GEMINI:
                return LocaleController.getString(R.string.AIChatProtocolGemini);
            default:
                return LocaleController.getString(R.string.AIChatProtocolOpenAi);
        }
    }

    private void showProtocolPicker() {
        Activity activity = getParentActivity();
        if (activity == null) {
            return;
        }
        CharSequence[] items = {
                LocaleController.getString(R.string.AIChatProtocolOpenAi),
                LocaleController.getString(R.string.AIChatProtocolAnthropic),
                LocaleController.getString(R.string.AIChatProtocolGemini)
        };
        new AlertDialog.Builder(activity, resourceProvider)
                .setTitle(LocaleController.getString(R.string.AIChatProtocol))
                .setItems(items, (dialog, which) -> {
                    selectedProtocol = which;
                    updateFormState();
                    if (listView != null && listView.adapter != null) {
                        listView.adapter.update(true);
                    }
                })
                .show();
    }

    private Service serviceFromFields() {
        return new Service(getFieldText(urlCell), getFieldText(modelCell), getFieldText(keyCell), selectedProtocol, reasoningEnabled);
    }

    private boolean canTest() {
        Activity activity = getParentActivity();
        return activity != null && !activity.isFinishing() && !activity.isDestroyed()
                && !isPaused() && !isFinished && !isFinishing() && !isRemovingFromStack()
                && currentAccount == UserConfig.selectedAccount;
    }

    private void saveConfig() {
        if (activeTest != null || !canTest() || !validateFields()) {
            return;
        }
        Service service = serviceFromFields();
        if (currentService != null) {
            service.setId(currentService.getId());
        }

        Service existing = findExistingService(service);
        boolean reasoningChanged = currentService != null && currentService.isReasoningEnabled() != reasoningEnabled;
        if (existing != null && !Objects.equals(existing, currentService)) {
            if (currentService != null) {
                BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.AIChatServiceDuplicate)).show();
            } else {
                useExistingService(existing);
            }
            return;
        }
        if (existing != null && !reasoningChanged) {
            applySelection(existing);
        } else {
            startTest(service, true);
        }
    }

    protected void saveVerifiedService(Service service) {
        if (currentService != null) {
            AiController.getInstance().updateService(currentService, service);
        } else {
            AiController.getInstance().addService(service);
        }
        applySelection(service);
    }

    private void useExistingService(Service existingService) {
        if (existingService.isReasoningEnabled() != reasoningEnabled) {
            existingService.setReasoningEnabled(reasoningEnabled);
            AiController.getInstance().saveServices();
        }
        applySelection(existingService);
        BulletinFactory.global().createSimpleBulletin(
                R.raw.chats_infotip,
                LocaleController.getString(R.string.AIChatServiceAlreadyExists),
                LocaleController.getString(R.string.AIChatServiceAlreadyExistsInfo)
        ).show();
    }

    private void applySelection(Service service) {
        AiConfig.setSelectedServices(service);
        getNotificationCenter().postNotificationName(NotificationCenter.servicesUpdated);
        finishFragment();
    }

    protected Service findExistingService(Service target) {
        for (Service s : AiController.getInstance().getAll()) {
            if (Objects.equals(s, target)) {
                return s;
            }
        }
        return null;
    }

    private boolean validateFields() {
        if (!isValidServiceUrl(getFieldText(urlCell))) {
            showFieldError(urlCell);
            return false;
        }
        if (getFieldText(modelCell).isEmpty()) {
            showFieldError(modelCell);
            return false;
        }
        if (getFieldText(keyCell).isEmpty()) {
            showFieldError(keyCell);
            return false;
        }
        return true;
    }

    private boolean isValidServiceUrl(String url) {
        if (TextUtils.isEmpty(url)) {
            return false;
        }
        Uri uri = Uri.parse(url);
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            return false;
        }
        String host = uri.getHost();
        return host != null && !host.isEmpty();
    }

    private EditTextCell getFieldForError(int errorCode, String errorMessage) {
        switch (errorCode) {
            case 400:
                return modelCell;
            case 401:
            case 403:
                return keyCell;
            case 404:
                if (errorMessage != null && errorMessage.toLowerCase(Locale.ROOT).contains("model")) {
                    return modelCell;
                }
                return urlCell;
            default:
                return null;
        }
    }

    private void showFieldError(EditTextCell cell) {
        if (cell == null) {
            return;
        }
        BotWebViewVibrationEffect.APP_ERROR.vibrate();
        shiftDp = -shiftDp;
        AndroidUtilities.shakeViewSpring(cell, shiftDp);
        cell.editText.requestFocus();
        AndroidUtilities.showKeyboard(cell.editText);
    }

    private void applyParsedServiceInput(ParsedServiceInput input) {
        updatingFields = true;
        if (!TextUtils.isEmpty(input.url)) {
            urlCell.setText(input.url);
            int detected = findPresetIndex(input.url, input.model);
            if (detected < getCustomPresetIndex()) {
                selectedProtocol = SERVICE_PRESETS[detected].protocol;
            }
        }
        if (!TextUtils.isEmpty(input.model)) {
            modelCell.setText(input.model);
        }
        if (!TextUtils.isEmpty(input.key)) {
            keyCell.setText(input.key);
        }
        forceCustomPreset = false;
        updatingFields = false;
        updateFormState();
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    private void startTest(Service service, boolean save) {
        ConnectionTest test = new ConnectionTest(service, save);
        test.dialog.setOnCancelListener(d -> test.cancel());
        if (showDialog(test.dialog, d -> test.cancel()) == null || !test.dialog.isShowing()) {
            return;
        }
        setActiveTest(test);
        try {
            test.stop = sendTestRequest(service, test);
        } catch (RuntimeException ignored) {
            test.onError(500, null);
        }
    }

    protected Runnable sendTestRequest(Service service, GenerationCallback callback) {
        Client client = new Client.Builder().account(currentAccount)
                .serviceOverride(service).roleOverride(Suggestions.ASSISTANT.getRole()).build();
        String requestId = client.getResponse("Say 'hi'.", false, false, null, false, callback);
        return () -> client.stopRequest(requestId);
    }

    protected void showTestResult(boolean success, int errorCode, String errorMessage) {
        if (success) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, LocaleController.getString(R.string.AIChatTestSuccess)).show();
        } else {
            if (errorCode == 0 && !TextUtils.isEmpty(errorMessage)) {
                BulletinFactory.of(this).createErrorBulletin(errorMessage).show();
            } else {
                AiController.showErrorBulletin(this, errorCode);
            }
            showFieldError(getFieldForError(errorCode, errorMessage));
        }
    }

    private void cancelTesting() {
        if (activeTest != null) {
            activeTest.cancel();
        }
    }

    /** Only the current request may consume its own result or dismiss its progress dialog. */
    private final class ConnectionTest implements GenerationCallback {
        final Service service;
        final boolean save;
        final int account = currentAccount;
        final AlertDialog dialog = new AlertDialog(getParentActivity(), AlertDialog.ALERT_TYPE_SPINNER);
        Runnable stop;

        ConnectionTest(Service service, boolean save) {
            this.service = service;
            this.save = save;
        }

        void cancel() {
            if (activeTest != this) return;
            setActiveTest(null);
            if (stop != null) stop.run();
            dialog.dismiss();
        }

        @Override public void onChunk(String chunk) {}

        @Override public void onResponse(String response) {
            if (response == null || response.trim().isEmpty()) {
                onError(500, null);
                return;
            }
            AndroidUtilities.runOnUIThread(() -> finish(true, 0, null));
        }

        @Override public void onError(int code, String message) {
            AndroidUtilities.runOnUIThread(() -> finish(false, code, message));
        }

        private void finish(boolean success, int code, String message) {
            if (activeTest != this) return;
            boolean current = canTest() && currentAccount == account && dialog.isShowing()
                    && service.getProtocol() == selectedProtocol && service.isReasoningEnabled() == reasoningEnabled
                    && service.getUrl().equals(getFieldText(urlCell)) && service.getModel().equals(getFieldText(modelCell))
                    && service.getKey().equals(getFieldText(keyCell));
            setActiveTest(null);
            dialog.dismiss();
            if (!current) return;
            if (success && save) {
                saveVerifiedService(service);
            } else {
                showTestResult(success, code, !save && code == 0 ? null : message);
            }
        }
    }

    private void fetchModels() {
        String url = getFieldText(urlCell);
        String key = getFieldText(keyCell);
        if (!isValidServiceUrl(url)) {
            showFieldError(urlCell);
            return;
        }
        if (key.isEmpty()) {
            showFieldError(keyCell);
            return;
        }
        Activity activity = getParentActivity();
        if (activity == null) {
            return;
        }
        AlertDialog progress = new AlertDialog(activity, 3);
        progress.show();

        Service service = new Service(url, getFieldText(modelCell), key, selectedProtocol);
        new Thread(() -> {
            try {
                List<String> models = fetchModelList(service);
                AndroidUtilities.runOnUIThread(() -> {
                    try {
                        progress.dismiss();
                    } catch (Exception ignored) {
                    }
                    if (models.isEmpty()) {
                        BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.AIError)).show();
                        return;
                    }
                    Activity act = getParentActivity();
                    if (act == null) {
                        return;
                    }
                    String[] items = models.toArray(new String[0]);
                    new AlertDialog.Builder(act, resourceProvider)
                            .setTitle(LocaleController.getString(R.string.AIChatServiceModel))
                            .setItems(items, (dialog, which) -> {
                                modelCell.setText(items[which]);
                                updateFormState();
                            })
                            .show();
                });
            } catch (Exception e) {
                String msg = e.getMessage() != null ? e.getMessage() : LocaleController.getString(R.string.AIError);
                AndroidUtilities.runOnUIThread(() -> {
                    try {
                        progress.dismiss();
                    } catch (Exception ignored) {
                    }
                    BulletinFactory.of(this).createErrorBulletin(msg).show();
                });
            }
        }).start();
    }

    private static List<String> fetchModelList(Service service) throws Exception {
        String normalized = Client.resolveBaseUrl(service);
        int protocol = service.getProtocol();
        OpenAICompatClient.LlmResponse<List<String>> resp;
        if (protocol == Service.PROTOCOL_CLAUDE || protocol == Service.PROTOCOL_GEMINI) {
            resp = NativeChatClient.fetchModels(protocol, normalized, service.getKey());
        } else {
            resp = OpenAICompatClient.fetchModels(normalized, service.getKey());
        }
        if (resp.data() == null || resp.data().isEmpty()) {
            throw new Exception(resp.error() != null ? resp.error() : "No models found");
        }
        List<String> result = new ArrayList<>(resp.data());
        Collections.sort(result);
        return result;
    }

    private void confirmDeleteService() {
        Activity activity = getParentActivity();
        if (currentService == null || activity == null) {
            return;
        }
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(LocaleController.getString(R.string.Delete))
                .setMessage(AndroidUtilities.replaceTags(
                        LocaleController.formatString(R.string.AIChatDeleteServiceInfo, currentService.getShortModel())))
                .setPositiveButton(LocaleController.getString(R.string.Delete), (d, w) -> deleteCurrentService())
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .create();
        showDialog(dialog);
        View button = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (button instanceof TextView) {
            ((TextView) button).setTextColor(Theme.getColor(Theme.key_text_RedBold));
        }
    }

    private void deleteCurrentService() {
        if (currentService == null) {
            return;
        }
        boolean wasSelected = currentService.isSelected();
        if (AiController.getInstance().removeService(currentService)) {
            if (wasSelected) {
                AiConfig.clearSelectedService();
                if (!AiController.getInstance().isServicesEmpty()) {
                    AiConfig.setSelectedServices(AiController.getInstance().getAll().get(0));
                }
            }
            getNotificationCenter().postNotificationName(NotificationCenter.servicesUpdated);
            finishFragment();
        }
    }

    private void updateClipboardState(boolean updateList) {
        Context context = fragmentView != null ? fragmentView.getContext() : getContext();
        updateClipboardState(context, updateList);
    }

    private void updateClipboardState(Context context, boolean updateList) {
        if (clipboardManager == null || context == null || !hasFields()) {
            return;
        }
        boolean oldHasPaste = pasteInput != null;
        boolean oldHasFields = pasteInput != null && pasteInput.hasServiceFields();

        String clipText = readClipboardText(context);
        ParsedServiceInput parsed = parseServiceInput(clipText);
        if (parsed != null && parsed.differsFrom(getFieldText(urlCell), getFieldText(modelCell), getFieldText(keyCell))) {
            pasteInput = parsed;
            pasteString = clipText;
        } else {
            pasteInput = null;
            pasteString = null;
        }

        boolean newHasPaste = pasteInput != null;
        boolean newHasFields = pasteInput != null && pasteInput.hasServiceFields();
        if (updateList && fragmentView != null && listView != null && listView.adapter != null) {
            if (oldHasPaste != newHasPaste || oldHasFields != newHasFields) {
                listView.adapter.update(true);
            }
        }
    }

    private String readClipboardText(Context context) {
        if (clipboardManager == null) {
            return null;
        }
        try {
            ClipData clip = clipboardManager.getPrimaryClip();
            if (clip == null || clip.getItemCount() <= 0) {
                return null;
            }
            CharSequence text = clip.getItemAt(0).coerceToText(context);
            return text != null ? text.toString() : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private ParsedServiceInput parseServiceInput(String text) {
        if (TextUtils.isEmpty(text)) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String[] rawLines = trimmed.split("\\r?\\n");
        ArrayList<String> lines = new ArrayList<>();
        for (String line : rawLines) {
            String t = line.trim();
            if (!t.isEmpty()) {
                lines.add(t);
            }
        }
        if (lines.size() >= 3 && isLikelyService(lines.get(0), lines.get(1), lines.get(2))) {
            return new ParsedServiceInput(lines.get(0), lines.get(1), lines.get(2));
        }
        for (int i = 0; i <= lines.size() - 3; i++) {
            if (isLikelyService(lines.get(i), lines.get(i + 1), lines.get(i + 2))) {
                return new ParsedServiceInput(lines.get(i), lines.get(i + 1), lines.get(i + 2));
            }
        }
        if (lines.size() == 1 && isLikelyApiKey(trimmed)) {
            return new ParsedServiceInput(null, null, trimmed);
        }
        return null;
    }

    private boolean isLikelyService(String url, String model, String key) {
        return isLikelyServiceUrl(url) && isLikelyModel(model) && isLikelyApiKey(key);
    }

    private boolean isLikelyServiceUrl(String text) {
        return !TextUtils.isEmpty(text) && (text.startsWith("https://") || text.startsWith("http://"));
    }

    private boolean isLikelyModel(String text) {
        return !TextUtils.isEmpty(text) && text.length() <= 128 && !WHITESPACE_PATTERN.matcher(text).matches();
    }

    private boolean isLikelyApiKey(String text) {
        return !TextUtils.isEmpty(text) && text.length() >= 20 && text.length() <= 512 && API_KEY_PATTERN.matcher(text).matches();
    }

    private boolean hasFields() {
        return urlCell != null && modelCell != null && keyCell != null;
    }

    private static String getFieldText(EditTextCell field) {
        if (field == null || field.getText() == null) {
            return "";
        }
        return field.getText().toString().trim();
    }

    private static String safeString(String value) {
        return value == null ? "" : value;
    }

    private static String trimTrailingSlashes(String value) {
        if (value == null) return "";
        String s = value.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static final class ServicePreset {
        final String name;
        final String url;
        final String model;
        final int protocol;

        ServicePreset(String name, String url, String model, int protocol) {
            this.name = name;
            this.url = url;
            this.model = model;
            this.protocol = protocol;
        }
    }

    private static final class ParsedServiceInput {
        final String url;
        final String model;
        final String key;

        ParsedServiceInput(String url, String model, String key) {
            this.url = url;
            this.model = model;
            this.key = key;
        }

        boolean hasServiceFields() {
            return !TextUtils.isEmpty(url) || !TextUtils.isEmpty(model);
        }

        boolean differsFrom(String currentUrl, String currentModel, String currentKey) {
            if (!TextUtils.isEmpty(url) && !Objects.equals(url, currentUrl)) {
                return true;
            }
            if (!TextUtils.isEmpty(model) && !Objects.equals(model, currentModel)) {
                return true;
            }
            return !TextUtils.isEmpty(key) && !Objects.equals(key, currentKey);
        }
    }
}
