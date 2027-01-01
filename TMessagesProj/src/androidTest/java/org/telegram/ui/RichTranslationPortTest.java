package org.telegram.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.telegram.ui.CanaryRegressionTest.activity;
import static org.telegram.ui.CanaryRegressionTest.instrumentation;
import static org.telegram.ui.CanaryRegressionTest.onUi;

import android.os.Bundle;
import android.text.Spanned;
import android.text.style.URLSpan;
import android.view.MotionEvent;

import org.junit.Test;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.RichMessageLayout;
import org.telegram.messenger.RichQuote;
import org.telegram.messenger.TranslateController;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_iv;
import org.telegram.tlgen.*;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatMessageCell;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;

import tw.nekomimi.nekogram.parts.RichMessageTransHelper;

public final class RichTranslationPortTest {
    private static final RichMessageTransHelper cache = RichMessageTransHelper.INSTANCE;
    private static final String LANGUAGE = "zh-CN";
    private static final String LINK = "https://example.invalid/notes";

    private static TL_iv.textPlain plain(String value) {
        TL_iv.textPlain text = new TL_iv.textPlain();
        text.text = value;
        return text;
    }

    private static TL_iv.textConcat concat(TL_iv.RichText... parts) {
        TL_iv.textConcat text = new TL_iv.textConcat();
        Collections.addAll(text.texts, parts);
        return text;
    }

    private static TL_iv.pageBlockPreformatted pre(String language, TL_iv.RichText text) {
        TL_iv.pageBlockPreformatted block = new TL_iv.pageBlockPreformatted();
        block.language = language;
        block.text = text;
        return block;
    }

    private static MessageObject article(int id, TLGen_RichMessage rich) {
        TLRPC.TL_message owner = new TLRPC.TL_message();
        owner.id = id;
        owner.out = true;
        owner.peer_id = new TLGen_Peer_peerUser();
        owner.peer_id.user_id = owner.dialog_id = 920288;
        owner.from_id = new TLGen_Peer_peerUser();
        owner.from_id.user_id = 920289;
        owner.date = 1700000000;
        owner.message = "";
        owner.flags2 |= TLObject.FLAG_13;
        owner.rich_message = rich;
        return new MessageObject(0, owner, false, false);
    }

    @Test
    public void automaticCollectionNeverIncludesPreformattedBlocksAndManualKeepsCodeProtected() {
        TLGen_RichMessage rich = new TLGen_RichMessage();
        TL_iv.pageBlockGroup group = new TL_iv.pageBlockGroup();
        TL_iv.pageBlockBlockquoteBlocks quote = new TL_iv.pageBlockBlockquoteBlocks();
        quote.blocks.add(group);
        rich.blocks.add(quote);
        ArrayList<String> expected = new ArrayList<>();
        for (String language : new String[]{null, "", "  ", "txt", "TEXT", "plain", " PlainText ", "plain text", "text/plain"}) {
            String text = "Update " + expected.size();
            group.blocks.add(pre(language, plain(text)));
            expected.add(text);
        }
        rich.blocks.add(pre("", plain(expected.get(0))));
        assertTrue(RichMessageTransHelper.collectPlainTexts(rich).isEmpty());
        assertEquals(expected, new ArrayList<>(RichMessageTransHelper.collectManualTexts(rich)));

        TLGen_RichMessage protectedOnly = new TLGen_RichMessage();
        TL_iv.textFixed fixed = new TL_iv.textFixed();
        fixed.text = plain("inline");
        TL_iv.textAutoUrl url = new TL_iv.textAutoUrl();
        url.text = plain(LINK);
        TL_iv.textUrl link = new TL_iv.textUrl();
        link.url = LINK;
        link.text = plain("link label");
        TL_iv.pageBlockPreformatted diff = pre("", plain("diff entry"));
        diff.diff = true;
        protectedOnly.blocks.add(diff);
        protectedOnly.blocks.add(pre("java", plain("inline")));
        protectedOnly.blocks.add(pre("unknown-language", plain("unknown")));
        protectedOnly.blocks.add(pre("text", concat(fixed, plain(" \n\t"), url, link, plain(LINK))));
        cache.putCachedTranslation(protectedOnly, LANGUAGE, "inline", "行内");
        assertTrue(RichMessageTransHelper.collectManualTexts(protectedOnly).isEmpty());
        assertFalse(cache.hasFullCache(protectedOnly, LANGUAGE, true));
    }

    @Test
    public void manualChangelogRebindsCopiesAndRestoresWithoutChangingSource() throws Exception {
        onUi(() -> {
            Theme.createChatResources(activity, false);
            String source = "  Release notes\n\n\tFixes & updates  \n";
            String shown = "  版本说明\n\n\t修复 & 更新  \n" + LINK;
            TLGen_RichMessage rich = new TLGen_RichMessage();
            TL_iv.textPlain notes = plain(source + LINK);
            rich.blocks.add(pre("", notes));
            MessageObject original = article(92881, rich);
            ChatActivity chat = new ChatActivity(new Bundle());
            Field selected = ChatActivity.class.getDeclaredField("selectedObject");
            selected.setAccessible(true);
            selected.set(chat, original);
            assertSame(original, chat.getMessageForTranslate());
            TLGen_RichMessage code = new TLGen_RichMessage();
            code.blocks.add(pre("java", plain(source)));
            selected.set(chat, article(92883, code));
            assertNull(chat.getMessageForTranslate());
            TranslateController controller = MessagesController.getInstance(0).getTranslateController();
            assertEquals(Collections.singleton(source), RichMessageTransHelper.collectManualTexts(rich));
            cache.putCachedTranslation(rich, "ZH_cn", source, "版本说明\n修复 & 更新");
            assertFalse(cache.hasFullCache(rich, LANGUAGE));
            assertTrue(cache.hasFullCache(rich, LANGUAGE, true));
            original.messageOwner.translatedRichMessage = new TLGen_RichMessage();
            controller.addAsManualTranslate(original);
            try {
                assertTrue(cache.prepareManualTranslation(original, LANGUAGE));
                original.messageOwner.translatedToLanguage = LANGUAGE;
                original.messageOwner.translated = true;
                MessageObject rebound = new MessageObject(0, original.messageOwner, true, false);
                assertTrue(RichMessageTransHelper.hasActiveTranslation(rebound));
                assertTrue(rebound.translated);
                assertSame(rich, rebound.getDisplayRichMessage());
                RichMessageLayout layout = rebound.richLayout;
                assertNotNull(layout);
                assertEquals(shown, layout.joinedText.toString());
                RichMessageLayout.RichPreformattedBlock card = (RichMessageLayout.RichPreformattedBlock) layout.blocks.get(0);
                assertEquals(shown, card.getLayout().getText().toString());
                assertEquals("<pre>修复 &amp; 更新</pre>", layout.getSelectionHtml(shown.indexOf("修复"), shown.indexOf("更新") + 2));
                assertNotNull(RichQuote.fromSelection(rebound, 0, shown.length()));
                String[] copied = new String[2];
                layout.setChatMessageCellDelegate(null, new ChatMessageCell.ChatMessageCellDelegate() {
                    @Override public void didPressRichCodeCopy(ChatMessageCell cell, String code, String language) {
                        copied[0] = code;
                        copied[1] = language;
                    }
                });
                for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
                    MotionEvent event = MotionEvent.obtain(0, 1, action, layout.getMinWidth() - AndroidUtilities.dp(12), AndroidUtilities.dp(12), 0);
                    try {
                        assertTrue(card.onTouchEvent(event));
                    } finally {
                        event.recycle();
                    }
                }
                assertEquals(shown, copied[0]);
                assertEquals("", copied[1]);
                controller.removeAsManualTranslate(rebound);
                cache.clearManualTranslation(rich);
                rebound.messageOwner.translated = false;
                assertTrue(layout.needsUpdate(rich, layout.getMaxWidth()));
                rebound.generateLayout(null);
                assertEquals(source + LINK, rebound.richLayout.joinedText.toString());
                assertSame(notes, rich.blocks.get(0).text);
                assertEquals(source + LINK, notes.text);
                instrumentation.checkpoint("manual rich translation: pre-only article, layout, selection, copy delegate, restore");
            } finally {
                controller.removeAsManualTranslate(original);
                cache.clearManualTranslation(rich);
            }
            return null;
        });
    }

    @Test
    public void cachedParagraphCannotTranslateProtectedNodesAutomaticCardsOrLaterEdits() throws Exception {
        onUi(() -> {
            Theme.createChatResources(activity, false);
            String label = "Release guide";
            TL_iv.textUrl link = new TL_iv.textUrl();
            link.url = LINK;
            link.text = plain(label);
            TL_iv.textFixed fixed = new TL_iv.textFixed();
            fixed.text = plain(label);
            TL_iv.pageBlockParagraph paragraph = new TL_iv.pageBlockParagraph();
            paragraph.text = concat(link, plain(" "), fixed);
            TL_iv.textBold bold = new TL_iv.textBold();
            bold.text = plain("New features");
            TLGen_RichMessage rich = new TLGen_RichMessage();
            rich.blocks.add(paragraph);
            rich.blocks.add(pre("text", concat(bold, plain(" "), fixed, plain(" "), link)));
            rich.blocks.add(pre("python", plain(label)));
            MessageObject msg = article(92882, rich);
            assertEquals(Collections.singleton(label), RichMessageTransHelper.collectPlainTexts(rich));
            assertEquals(Arrays.asList(label, "New features"), new ArrayList<>(RichMessageTransHelper.collectManualTexts(rich)));
            cache.putCachedTranslation(rich, LANGUAGE, label, "指南");
            msg.messageOwner.translated = true;
            msg.messageOwner.translatedToLanguage = LANGUAGE;
            assertTrue(RichMessageTransHelper.hasActiveTranslation(msg));
            assertFalse(cache.prepareManualTranslation(msg, LANGUAGE));
            cache.putCachedTranslation(rich, LANGUAGE, "New features", " ");
            assertFalse(cache.prepareManualTranslation(msg, LANGUAGE));
            cache.putCachedTranslation(rich, LANGUAGE, "New features", "新功能");
            int width = AndroidUtilities.dp(320);
            RichMessageLayout automatic = new RichMessageLayout(msg, width, null);
            assertEquals("指南 Release guide\nNew features Release guide Release guide\nRelease guide", automatic.joinedText.toString());
            TranslateController controller = MessagesController.getInstance(0).getTranslateController();
            controller.addAsManualTranslate(msg);
            try {
                assertTrue(cache.prepareManualTranslation(msg, LANGUAGE));
                assertTrue(automatic.needsUpdate(rich, width));
                RichMessageLayout manual = new RichMessageLayout(msg, width, automatic);
                assertEquals("指南 Release guide\n新功能 Release guide Release guide\nRelease guide", manual.joinedText.toString());
                Spanned first = (Spanned) manual.textBlocks.get(0).getLayout().getText();
                URLSpan[] urls = first.getSpans(0, first.length(), URLSpan.class);
                assertEquals(1, urls.length);
                assertEquals(LINK, urls[0].getURL());
                assertEquals("指南", first.subSequence(first.getSpanStart(urls[0]), first.getSpanEnd(urls[0])).toString());
                int start = manual.textBlockCharOffsets.get(1);
                assertEquals("<pre language=\"text\">新功能</pre>", manual.getSelectionHtml(start, start + 3));
                TLGen_RichMessage edit = new TLGen_RichMessage();
                edit.blocks.add(pre("", plain(label)));
                msg.messageOwner.rich_message = edit;
                assertFalse(RichMessageTransHelper.isManualTranslation(msg));
                assertFalse(RichMessageTransHelper.hasActiveTranslation(msg));
                assertEquals(label, new RichMessageLayout(msg, width, manual).joinedText.toString());
                instrumentation.checkpoint("manual rich translation: partial cache, links, inline and language code, auto and edit isolation");
            } finally {
                controller.removeAsManualTranslate(msg);
                cache.clearManualTranslation(rich);
            }
            return null;
        });
    }
}
