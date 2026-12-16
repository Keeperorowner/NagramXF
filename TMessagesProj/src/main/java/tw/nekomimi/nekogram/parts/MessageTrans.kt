package tw.nekomimi.nekogram.parts

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.BuildVars
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.TranslateController
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_iv
import org.telegram.ui.ChatActivity
import tw.nekomimi.nekogram.NekoConfig
import tw.nekomimi.nekogram.helpers.MessageHelper
import tw.nekomimi.nekogram.translate.Translator
import tw.nekomimi.nekogram.translate.code2Locale
import tw.nekomimi.nekogram.translate.locale2code
import tw.nekomimi.nekogram.translate.source.LLMTranslator
import tw.nekomimi.nekogram.utils.AlertUtil
import tw.nekomimi.nekogram.utils.AppScope
import xyz.nextalone.nagram.NaConfig
import java.util.Locale
import java.util.WeakHashMap

// const val TRANSLATE_MODE_WITH_ORIGINAL_OFF = 0
const val TRANSLATE_MODE_WITH_ORIGINAL_MANUAL_ONLY = 1
const val TRANSLATE_MODE_WITH_ORIGINAL_ALL = 2

const val TRANSLATION_SEPARATOR = "\n\n--------\n\n"

object RichMessageTransHelper {
    private const val MAX_CACHE_SIZE = 2048

    private data class CacheKey(val language: String, val text: String)

    private val cache = object : LinkedHashMap<CacheKey, String>(MAX_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, String>?): Boolean {
            return size > MAX_CACHE_SIZE
        }
    }
    private val messageCache = WeakHashMap<TL_iv.RichMessage, MutableMap<CacheKey, String>>()

    @JvmStatic
    fun isTranslated(messageObject: MessageObject?): Boolean {
        val message = messageObject?.messageOwner ?: return false
        return message.rich_message != null &&
                message.translated &&
                !message.translatedToLanguage.isNullOrBlank()
    }

    @JvmStatic
    fun getTranslatedLanguage(messageObject: MessageObject?): String? {
        return if (isTranslated(messageObject)) {
            normalizeLanguage(messageObject?.messageOwner?.translatedToLanguage)
        } else {
            null
        }
    }

    @JvmStatic
    fun getCachedTranslation(messageObject: MessageObject?, text: String?): String? {
        val language = getTranslatedLanguage(messageObject) ?: return null
        val richMessage = messageObject?.messageOwner?.rich_message
        if (text.isNullOrEmpty()) return null
        return getCachedTranslation(richMessage, language, text)
    }

    fun getCachedTranslation(richMessage: TL_iv.RichMessage?, language: String, text: String): String? {
        synchronized(cache) {
            val key = CacheKey(normalizeLanguage(language), text)
            return richMessage?.let { messageCache[it]?.get(key) } ?: cache[key]
        }
    }

    fun putCachedTranslation(richMessage: TL_iv.RichMessage?, language: String, text: String, translated: String) {
        synchronized(cache) {
            val key = CacheKey(normalizeLanguage(language), text)
            cache[key] = translated
            if (richMessage != null) {
                messageCache.getOrPut(richMessage) { HashMap() }[key] = translated
            }
        }
    }

    fun hasFullCache(richMessage: TL_iv.RichMessage?, language: String): Boolean {
        if (richMessage == null) return false
        val texts = collectPlainTexts(richMessage)
        if (texts.isEmpty()) return false
        val normalizedLanguage = normalizeLanguage(language)
        synchronized(cache) {
            val currentMessageCache = messageCache.getOrPut(richMessage) { HashMap() }
            texts.forEach { text ->
                val key = CacheKey(normalizedLanguage, text)
                val translated = currentMessageCache[key] ?: cache[key] ?: return false
                currentMessageCache[key] = translated
            }
            return true
        }
    }

    @JvmStatic
    fun hasActiveTranslation(messageObject: MessageObject?): Boolean {
        val language = getTranslatedLanguage(messageObject) ?: return false
        return hasFullCache(messageObject?.messageOwner?.rich_message, language)
    }

    @JvmStatic
    fun translateRichMessage(
        messageObject: MessageObject?,
        language: String?,
        callback: Utilities.Callback<Boolean>,
    ) {
        val richMessage = messageObject?.messageOwner?.rich_message
        if (richMessage == null || language.isNullOrBlank()) {
            AndroidUtilities.runOnUIThread { callback.run(false) }
            return
        }
        val target = language.code2Locale
        val targetLanguage = normalizeLanguage(language)
        val effectiveProvider = if (NekoConfig.translationProvider.Int() == Translator.providerTelegram) {
            Translator.providerGoogle
        } else {
            0
        }
        AppScope.io.launch {
            val texts = collectPlainTexts(richMessage)
                .filter { getCachedTranslation(richMessage, targetLanguage, it) == null }
            val dispatcher = Dispatchers.IO.limitedParallelism(5)
            val success = runCatching {
                supervisorScope {
                    texts.map { text ->
                        async(dispatcher) {
                            if (!isActive) return@async
                            val translated = Translator.translate(target, text, effectiveProvider)
                            putCachedTranslation(richMessage, targetLanguage, text, translated)
                        }
                    }.awaitAll()
                }
                hasFullCache(richMessage, targetLanguage)
            }.getOrDefault(false)
            AndroidUtilities.runOnUIThread { callback.run(success) }
        }
    }

    @JvmStatic
    fun collectPlainTexts(richMessage: TL_iv.RichMessage?): LinkedHashSet<String> {
        val texts = LinkedHashSet<String>()
        richMessage?.blocks?.forEach { collectBlock(it, texts) }
        return texts
    }

    @JvmStatic
    fun normalizeLanguage(language: String?): String {
        return language.orEmpty().replace('_', '-').lowercase(Locale.ROOT)
    }

    private fun collectCaption(caption: TL_iv.PageCaption?, out: MutableSet<String>) {
        collectRichText(caption?.text, out)
        collectRichText(caption?.credit, out)
    }

    private fun collectBlock(block: TL_iv.PageBlock?, out: MutableSet<String>) {
        if (block == null) return
        when (block) {
            is TL_iv.pageBlockPreformatted -> return
            is TL_iv.pageBlockBlockquote -> {
                collectRichText(block.text, out)
                collectRichText(block.caption, out)
                return
            }
            is TL_iv.pageBlockBlockquoteBlocks -> {
                block.blocks.forEach { collectBlock(it, out) }
                collectRichText(block.caption, out)
                return
            }
        }

        collectRichText(block.text, out)
        when (block) {
            is TL_iv.pageBlockAuthorDate -> collectRichText(block.author, out)
            is TL_iv.pageBlockList -> block.items.forEach { item ->
                when (item) {
                    is TL_iv.TL_pageListItemText -> collectRichText(item.text, out)
                    is TL_iv.TL_pageListItemBlocks -> item.blocks.forEach { collectBlock(it, out) }
                }
            }
            is TL_iv.pageBlockPullquote -> collectRichText(block.caption, out)
            is TL_iv.pageBlockCover -> collectBlock(block.cover, out)
            is TL_iv.pageBlockEmbedPost -> {
                block.blocks.forEach { collectBlock(it, out) }
                collectCaption(block.caption, out)
            }
            is TL_iv.pageBlockCollage -> {
                block.items.forEach { collectBlock(it, out) }
                collectCaption(block.caption, out)
            }
            is TL_iv.pageBlockSlideshow -> {
                block.items.forEach { collectBlock(it, out) }
                collectCaption(block.caption, out)
            }
            is TL_iv.pageBlockTable -> {
                collectRichText(block.title, out)
                block.rows.forEach { row ->
                    row.cells.forEach { cell ->
                        collectRichText(cell.text, out)
                    }
                }
            }
            is TL_iv.pageBlockOrderedList -> block.items.forEach { item ->
                when (item) {
                    is TL_iv.TL_pageListOrderedItemText -> collectRichText(item.text, out)
                    is TL_iv.TL_pageListOrderedItemBlocks -> item.blocks.forEach { collectBlock(it, out) }
                }
            }
            is TL_iv.pageBlockDetails -> {
                block.blocks.forEach { collectBlock(it, out) }
                collectRichText(block.title, out)
            }
            is TL_iv.pageBlockRelatedArticles -> collectRichText(block.title, out)
            else -> collectCaption(block.caption, out)
        }
    }

    private fun collectRichText(richText: TL_iv.RichText?, out: MutableSet<String>) {
        when (richText) {
            null,
            is TL_iv.textEmpty,
            is TL_iv.textFixed,
            is TL_iv.textEmail,
            is TL_iv.textPhone,
            is TL_iv.textMention,
            is TL_iv.textHashtag,
            is TL_iv.textBotCommand,
            is TL_iv.textCashtag,
            is TL_iv.textAutoUrl,
            is TL_iv.textAutoEmail,
            is TL_iv.textAutoPhone,
            is TL_iv.textTonAddress,
            is TL_iv.textBankCard,
            is TL_iv.textMentionName -> return
            is TL_iv.textPlain -> {
                val text = richText.text
                if (!text.isNullOrBlank()) {
                    out.add(text)
                }
            }
            is TL_iv.textConcat -> richText.texts.forEach { collectRichText(it, out) }
            else -> collectRichText(richText.text, out)
        }
    }
}

private val ChatActivity.translateController: TranslateController
    get() = messagesController.translateController


@JvmName("translateMessages")
fun ChatActivity.translateMessagesWithProvider(provider: Int) =
    translateMessages(provider = provider)

@JvmName("translateMessages")
fun ChatActivity.translateMessagesWithMessages(messages: List<MessageObject>) =
    translateMessages(messages = messages)

@JvmOverloads
fun ChatActivity.translateMessages(
    targetLocale: Locale = NekoConfig.translateToLang.String().code2Locale,
    provider: Int = 0,
    messages: List<MessageObject> = messageForTranslate?.let { listOf(it) }
        ?: selectedObjectGroup?.messages
        ?: emptyList()
) {
    if (messages.any { translateController.isTranslating(it) }) return

    val targetLanguage = targetLocale.toLanguageTag()
    val translatorMode = NaConfig.translatorMode.Int()
    val canReuseCache = provider == 0

    // Check if all messages are already translated, hide translation if so
    val allTranslated = messages.all { msg ->
        if (msg.isRich) {
            RichMessageTransHelper.hasActiveTranslation(msg)
        } else {
            msg.isTranslated
        }
    }
    if (allTranslated) {
        messages.forEach { msg ->
            hideTranslation(msg, translatorMode)
        }
        return
    }

    // Try to use cached translation if available
    if (canReuseCache) {
        applyCachedTranslations(messages, targetLanguage, translatorMode)
    }

    // Filter messages that actually need translation
    val messagesToTranslate = messages.filter { msg ->
        msg.needsTranslation(canReuseCache, targetLanguage, translateController)
    }

    if (messagesToTranslate.isEmpty()) return

    // Mark messages as translating
    messagesToTranslate.forEach { msg ->
        messageHelper.detectLanguageNow(msg)
        translateController.addAsTranslatingItem(msg)
        translateController.addAsManualTranslate(msg)
        notificationCenter.postNotificationName(NotificationCenter.messageTranslating, msg)
    }

    // Perform translations concurrently
    val dispatcher = Dispatchers.IO.limitedParallelism(5)

    AppScope.io.launch {
        supervisorScope {
            messagesToTranslate.map { msg ->
                launch(dispatcher) {
                    if (!isActive) return@launch
                    translateSingleMessage(
                        msg,
                        provider,
                        targetLocale,
                        targetLanguage,
                        translatorMode,
                        canReuseCache
                    )
                }
            }.joinAll()
        }
    }
}

private suspend fun ChatActivity.translateSingleMessage(
    msg: MessageObject,
    provider: Int,
    targetLocale: Locale,
    targetLanguage: String,
    translatorMode: Int,
    canReuseCache: Boolean,
) {
    val needsSummary = msg.needsSummaryTranslation(canReuseCache, targetLanguage)
    val needsOriginal = msg.needsOriginalTranslation(canReuseCache, targetLanguage)

    val shouldUseContext = shouldUseLlmContext(provider)
    val llmContext = if (shouldUseContext) {
        buildLlmContext(this@translateSingleMessage, msg)
    } else null

    // Translate summary if needed
    if (needsSummary) {
        val success =
            translateSummary(msg, targetLocale, provider, llmContext)
        if (!success) return
    }

    // Translate original content if needed
    if (needsOriginal) {
        val success = when {
            msg.isRich -> translateRichMessageContent(msg, targetLocale, provider, canReuseCache)
            msg.isPoll -> translatePoll(msg, targetLocale, provider) &&
                    (msg.messageOwner.message.isNullOrEmpty() ||
                            translateMessageContent(msg, targetLocale, provider, translatorMode, llmContext))
            else -> translateMessageContent(
                msg,
                targetLocale,
                provider,
                translatorMode,
                llmContext,
            )
        }
        if (!success) return

        msg.messageOwner.translatedToLanguage =
            targetLocale.locale2code.lowercase(Locale.getDefault())
    }

    // Mark translation as complete
    finalizeTranslation(msg, translatorMode)
}

private suspend fun ChatActivity.translateSummary(
    msg: MessageObject,
    targetLocale: Locale,
    provider: Int,
    llmContext: String?,
): Boolean {
    val summaryText = msg.messageOwner.summaryText ?: return false

    // Translate summary
    val translatedSummary = runCatching {
        translateText(targetLocale, summaryText.text, summaryText.entities, provider, llmContext)
    }.getOrElse { e ->
        handleTranslationError(parentActivity, e, msg, translateController) {
            translateMessages(targetLocale, provider, listOf(msg))
        }
        return false
    }

    // Store translated summary
    msg.messageOwner.translatedSummaryText = translatedSummary
    msg.messageOwner.translatedSummaryLanguage = targetLocale.locale2code.lowercase(Locale.getDefault())

    return true
}

private suspend fun ChatActivity.translateRichMessageContent(
    msg: MessageObject,
    target: Locale,
    provider: Int = 0,
    canReuseCache: Boolean = true,
): Boolean {
    val richMessage = msg.messageOwner.rich_message ?: return false
    val targetLanguage = RichMessageTransHelper.normalizeLanguage(target.locale2code)
    val effectiveProvider = when {
        provider != 0 -> provider
        NekoConfig.translationProvider.Int() == Translator.providerTelegram -> Translator.providerGoogle
        else -> 0
    }
    val texts = RichMessageTransHelper.collectPlainTexts(richMessage).let { all ->
        if (canReuseCache) {
            all.filter { RichMessageTransHelper.getCachedTranslation(richMessage, targetLanguage, it) == null }
        } else {
            all
        }
    }

    val dispatcher = Dispatchers.IO.limitedParallelism(5)
    return runCatching {
        supervisorScope {
            texts.map { text ->
                async(dispatcher) {
                    if (!isActive) return@async
                    val translated = Translator.translate(target, text, effectiveProvider)
                    RichMessageTransHelper.putCachedTranslation(richMessage, targetLanguage, text, translated)
                }
            }.awaitAll()
        }
        RichMessageTransHelper.hasFullCache(richMessage, targetLanguage)
    }.getOrElse { e ->
        handleTranslationError(parentActivity, e, msg, translateController) {
            translateMessages(target, provider, listOf(msg))
        }
        false
    }
}

private suspend fun ChatActivity.translatePoll(
    msg: MessageObject,
    target: Locale,
    provider: Int
): Boolean {
    val poll = (msg.messageOwner.media as TLRPC.TL_messageMediaPoll).poll

    // Translate question
    val translatedQuestion = runCatching {
        Translator.translate(target, poll.question.text, provider)
    }.getOrElse { e ->
        handleTranslationError(parentActivity, e, msg, translateController) {
            translateMessages(target, provider, listOf(msg))
        }
        return false
    }
    poll.translatedQuestion = translatedQuestion

    // Translate answers
    for (answer in poll.answers) {
        val translatedAnswer = runCatching {
            Translator.translate(target, answer.text.text, provider)
        }.getOrElse { e ->
            handleTranslationError(parentActivity, e, msg, translateController) {
                translateMessages(target, provider, listOf(msg))
            }
            return false
        }
        answer.translatedText = translatedAnswer
    }

    return true
}

private suspend fun ChatActivity.translateMessageContent(
    msg: MessageObject,
    target: Locale,
    provider: Int,
    translatorMode: Int,
    llmContext: String?
): Boolean {
    val result = runCatching {
        translateText(
            target,
            msg.messageOwner.message,
            msg.messageOwner.entities,
            provider,
            llmContext
        )
    }.getOrElse { e ->
        handleTranslationError(parentActivity, e, msg, translateController) {
            translateMessages(target, provider, listOf(msg))
        }
        return false
    }

    val keepOriginal = MessageHelper.shouldKeepOriginalForManualTranslation(translatorMode)
    msg.messageOwner.translatedMessage = MessageHelper.buildTranslatedDisplayText(
        msg.messageOwner.message,
        result,
        keepOriginal
    )
    msg.messageOwner.translatedText = result

    return true
}

private suspend fun ChatActivity.finalizeTranslation(
    msg: MessageObject,
    translatorMode: Int
) {
    translateController.removeAsTranslatingItem(msg)
    msg.messageOwner.translated = true

    // Persist translation to storage
    if (!msg.isRich && !BuildVars.LOGS_ENABLED) {
        MessagesStorage.getInstance(currentAccount).updateMessageCustomParams(
            msg.dialogId, msg.messageOwner
        )
    }

    // Update UI
    val keepOriginal = MessageHelper.shouldKeepOriginalForManualTranslation(translatorMode)
    if (msg.isRich) {
        withContext(Dispatchers.Main) {
            messageHelper.resetMessageContent(dialogId, msg)
        }
    } else if (msg.messageOwner.summarizedOpen) {
        AndroidUtilities.runOnUIThread {
            postTranslatedNotification(msg)
            notificationCenter.postNotificationName(NotificationCenter.updateInterfaces, 0)
        }
    } else if (msg.messageOwner.translatedText != null && !keepOriginal) {
        AndroidUtilities.runOnUIThread {
            postTranslatedNotification(msg)
            notificationCenter.postNotificationName(NotificationCenter.updateInterfaces, 0)
        }
    } else {
        withContext(Dispatchers.Main) {
            clearTranslated(msg, currentAccount, false)
            refreshTranslationContent(msg)
        }
    }
}

private fun ChatActivity.postTranslatedNotification(msg: MessageObject) {
    if (msg.messageOwner.summarizedOpen) {
        notificationCenter.postNotificationName(
            NotificationCenter.messageTranslated, msg, true
        )
    } else {
        notificationCenter.postNotificationName(
            NotificationCenter.messageTranslated, msg
        )
    }
}

private fun ChatActivity.refreshTranslationContent(msg: MessageObject) {
    if (isFeedSearch && !msg.isRich && !msg.isPoll && getValidGroupedMessage(msg) != null) {
        postTranslatedNotification(msg)
    } else {
        messageHelper.resetMessageContent(dialogId, msg)
    }
}

private fun ChatActivity.hideTranslation(
    msg: MessageObject,
    translatorMode: Int,
) {
    translateController.removeAsTranslatingItem(msg)
    translateController.removeAsManualTranslate(msg)
    msg.messageOwner.translated = false
    msg.messageOwner.translatedMessage = null
    if (msg.isRich) {
        AndroidUtilities.runOnUIThread {
            messageHelper.resetMessageContent(dialogId, msg)
        }
        return
    }

    AndroidUtilities.runOnUIThread {
        if ((MessageHelper.shouldKeepOriginalForManualTranslation(translatorMode) && !msg.messageOwner.summarizedOpen) || msg.isPoll) {
            refreshTranslationContent(msg)
        } else {
            postTranslatedNotification(msg)
        }
    }
}

private fun ChatActivity.applyCachedTranslations(
    messages: List<MessageObject>,
    targetLanguage: String,
    translatorMode: Int,
) {
    val hasCachedTranslation = messages.any { msg ->
        msg.isTranslatedPoll() ||
            (msg.isRich && RichMessageTransHelper.hasFullCache(msg.messageOwner.rich_message, targetLanguage)) ||
            (msg.messageOwner.translatedText?.text?.isNotEmpty() == true) ||
            (
                msg.messageOwner.summarizedOpen &&
                    msg.messageOwner.translatedSummaryText?.text?.isNotEmpty() == true &&
                    !MessageHelper.isLegacyTranslatedSummary(msg.messageOwner.summaryText, msg.messageOwner.translatedSummaryText)
            )
    }
    if (!hasCachedTranslation) return

    messages.forEach { msg ->
        if (msg.isRich) {
            if (!RichMessageTransHelper.hasFullCache(msg.messageOwner.rich_message, targetLanguage)) {
                return@forEach
            }
            translateController.removeAsTranslatingItem(msg)
            translateController.addAsManualTranslate(msg)
            msg.messageOwner.translated = true
            msg.messageOwner.translatedToLanguage = targetLanguage
            AndroidUtilities.runOnUIThread {
                messageHelper.resetMessageContent(dialogId, msg)
            }
            return@forEach
        }

        if (!msg.matchesCachedLanguage(targetLanguage)) return@forEach

        translateController.removeAsTranslatingItem(msg)
        translateController.addAsManualTranslate(msg)
        msg.messageOwner.translated = true
        msg.messageOwner.translatedMessage = if (!msg.messageOwner.summarizedOpen && msg.messageOwner.translatedText != null) {
            MessageHelper.buildTranslatedDisplayText(
                msg.messageOwner.message,
                msg.messageOwner.translatedText,
                MessageHelper.shouldKeepOriginalForManualTranslation(translatorMode)
            )
        } else {
            null
        }

        AndroidUtilities.runOnUIThread {
            when {
                msg.messageOwner.summarizedOpen -> {
                    postTranslatedNotification(msg)
                    notificationCenter.postNotificationName(
                        NotificationCenter.updateInterfaces, 0
                    )
                }

                msg.isPoll -> {
                    messageHelper.resetMessageContent(dialogId, msg)
                }

                MessageHelper.shouldKeepOriginalForManualTranslation(translatorMode) -> {
                    refreshTranslationContent(msg)
                }

                else -> {
                    notificationCenter.postNotificationName(
                        NotificationCenter.messageTranslating, msg
                    )
                    postTranslatedNotification(msg)
                }
            }
        }
    }
}

private fun MessageObject.needsTranslation(
    canReuseCache: Boolean,
    targetLanguage: String,
    controller: TranslateController
): Boolean {
    if (controller.isTranslating(this)) return false

    val hasRichText = isRich && RichMessageTransHelper.collectPlainTexts(messageOwner.rich_message).isNotEmpty()

    if (!(hasRichText || isPoll || messageOwner.message.isNotEmpty())) return false

    val needsSummary = needsSummaryTranslation(canReuseCache, targetLanguage)
    val needsOriginal = needsOriginalTranslation(canReuseCache, targetLanguage)

    return needsSummary || needsOriginal
}

private fun MessageObject.needsSummaryTranslation(
    canReuseCache: Boolean,
    targetLanguage: String
): Boolean {
    if (!messageOwner.summarizedOpen) return false

    return !canReuseCache ||
            messageOwner.translatedSummaryText?.text.isNullOrEmpty() ||
            MessageHelper.isLegacyTranslatedSummary(messageOwner.summaryText, messageOwner.translatedSummaryText) ||
            !messageOwner.translatedSummaryLanguage.equals(targetLanguage, ignoreCase = true)
}

private fun MessageObject.needsOriginalTranslation(
    canReuseCache: Boolean,
    targetLanguage: String
): Boolean {
    if (!canReuseCache) return true

    val languageMatches =
        messageOwner.translatedToLanguage.equals(targetLanguage, ignoreCase = true)

    return when {
        isRich -> {
            !RichMessageTransHelper.isTranslated(this) || !languageMatches
                    || !RichMessageTransHelper.hasFullCache(messageOwner.rich_message, targetLanguage)
        }
        isPoll -> !isTranslatedPoll() || !languageMatches

        else -> messageOwner.translatedText?.text.isNullOrEmpty() || !languageMatches
    }
}

private fun MessageObject.matchesCachedLanguage(targetLanguage: String): Boolean {
    return if (messageOwner.summarizedOpen) {
        messageOwner.translatedSummaryText?.text?.isNotEmpty() == true &&
                !MessageHelper.isLegacyTranslatedSummary(messageOwner.summaryText, messageOwner.translatedSummaryText) &&
                messageOwner.translatedSummaryLanguage.equals(targetLanguage, ignoreCase = true)
    } else {
        messageOwner.translatedToLanguage.equals(targetLanguage, ignoreCase = true)
    }
}

private fun MessageObject.isTranslatedPoll() =
    isPoll && (messageOwner.media as? TLRPC.TL_messageMediaPoll)?.poll?.let { poll ->
        poll.translatedQuestion?.isNotEmpty() == true && poll.answers.all { it.translatedText?.isNotEmpty() == true }
    } ?: false

private suspend fun translateText(
    target: Locale,
    text: String,
    entities: ArrayList<TLRPC.MessageEntity>?,
    provider: Int,
    llmContext: String?
): TLRPC.TL_textWithEntities {
    val safeEntities = entities ?: ArrayList()

    return if (llmContext != null) {
        LLMTranslator.withTranslationContext(llmContext) {
            Translator.translate(target, text, safeEntities, provider)
        }
    } else {
        Translator.translate(target, text, safeEntities, provider)
    }
}

private fun handleTranslationError(
    parentActivity: Context?,
    throwable: Throwable,
    messageObject: MessageObject,
    controller: TranslateController,
    retryAction: () -> Unit
) {
    controller.removeAsTranslatingItem(messageObject)
    controller.removeAsManualTranslate(messageObject)

    if (parentActivity != null) {
        AlertUtil.showTransFailedDialog(
            parentActivity,
            throwable is UnsupportedOperationException,
            throwable.message ?: throwable.javaClass.simpleName
        ) {
            retryAction()
        }
    }
}

private fun clearTranslated(
    messageObject: MessageObject,
    currentAccount: Int,
    clearTranslatedText: Boolean
) {
    if (clearTranslatedText) {
        messageObject.messageOwner.translatedText = null
    }
    messageObject.messageOwner.translatedPoll = null
    MessagesStorage.getInstance(currentAccount).updateMessageCustomParams(
        messageObject.dialogId, messageObject.messageOwner
    )
}

private fun shouldUseLlmContext(provider: Int): Boolean {
    val effectiveProvider = provider.takeIf { it != 0 } ?: NekoConfig.translationProvider.Int()
    return effectiveProvider == Translator.providerLLMTranslator && NaConfig.llmUseContext.Bool()
}

private fun extractLlmContextText(message: MessageObject): String? {
    val text = MessageHelper.getMessagePlainText(message, null)?.trim().orEmpty()
    if (text.isEmpty()) return null
    if (MessageHelper.shouldSkipTranslation(text)) return null
    return text
}

private fun buildLlmContext(chatActivity: ChatActivity, message: MessageObject): String? {
    val maxMessages = LLMTranslator.getContextMessageLimit()
    if (maxMessages <= 0) return null

    val seen = HashSet<String>(maxMessages * 2)

    fun extractWithDedup(candidate: MessageObject): String? {
        val key = "${candidate.dialogId}:${candidate.id}"
        if (!seen.add(key)) return null
        return extractLlmContextText(candidate)
    }

    // Reply chain
    val replyChainTexts = ArrayList<String>()
    var reply = message.replyMessageObject
    var isDirectReplyIncluded = false
    while (reply != null && replyChainTexts.size < maxMessages) {
        val text = extractWithDedup(reply)
        if (text != null) {
            replyChainTexts.add(text)
            if (reply === message.replyMessageObject) isDirectReplyIncluded = true
        }
        reply = reply.replyMessageObject
    }
    if (replyChainTexts.isNotEmpty()) {
        replyChainTexts.reverse() // oldest first
    }

    // Context messages
    val contextTexts = ArrayList<String>()
    val currentChat = chatActivity.currentChat
    if (currentChat == null || !ChatObject.isChannelAndNotMegaGroup(currentChat)) {
        val messages = chatActivity.chatAdapter?.messages
        if (messages != null) {
            val index = messages.indexOf(message).takeIf { it >= 0 }
                ?: messages.indexOfFirst { it.dialogId == message.dialogId && it.id == message.id }
                    .takeIf { it >= 0 }
            if (index != null) {
                val remaining = maxMessages - replyChainTexts.size
                for (i in (index + 1) until messages.size) {
                    if (contextTexts.size >= remaining) break
                    val msg = messages[i]
                    if (msg.isAyuDeleted) continue
                    extractWithDedup(msg)?.let { contextTexts.add(it) }
                }
                if (contextTexts.isNotEmpty()) {
                    contextTexts.reverse() // oldest first
                }
            }
        }
    }

    if (replyChainTexts.isEmpty() && contextTexts.isEmpty()) return null

    return buildString {
        val dialogTitle = DialogObject.getName(chatActivity.currentAccount, message.dialogId).trim()
        if (dialogTitle.isNotEmpty()) {
            append("Chat: ").append(dialogTitle).append("\n\n")
        }

        if (replyChainTexts.isNotEmpty()) {
            append("Reply chain (oldest → newest):\n")
            replyChainTexts.forEachIndexed { index, text ->
                append("R").append(index + 1).append(": ").append(text).append('\n')
            }
            if (isDirectReplyIncluded) {
                append("\nMessage to translate replies to: R").append(replyChainTexts.size).append('\n')
            } else if (message.replyMessageObject != null) {
                append("\nMessage to translate is a reply, but the replied message text is unavailable.\n")
            }
            append('\n')
        }

        if (contextTexts.isNotEmpty()) {
            append("Other context messages (chronological):\n")
            contextTexts.forEachIndexed { index, text ->
                append("C").append(index + 1).append(": ").append(text).append('\n')
            }
        }
    }.trim().takeIf { it.isNotEmpty() }
}
