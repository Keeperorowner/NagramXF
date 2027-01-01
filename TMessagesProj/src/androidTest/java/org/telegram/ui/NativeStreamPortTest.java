package org.telegram.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.exteragram.messenger.ai.data.Service;
import com.exteragram.messenger.ai.network.NativeChatClient;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.function.BooleanSupplier;

import tw.nekomimi.nekogram.llm.net.OpenAICompatClient;

/** Exercise the production reader without creating an HTTP call. */
public final class NativeStreamPortTest {
    private static final String CLAUDE = "data: {\"type\":\"content_block_delta\",\"delta\":{\"text\":\"hello\"}}\n";
    private static final String GEMINI = "{\"candidates\":[{\"content\":{\"parts\":[{\"thought\":true,\"text\":\"internal\"},{\"text\":\"hello\"}]}}]}";

    private static final class Progress implements OpenAICompatClient.StreamCallback {
        int thinking;
        String last;
        @Override public void onThinking() { thinking++; }
        @Override public void onChunk(String value) { last = value; }
        @Override public void onError(int code, String error) { fail("Unexpected terminal callback from reader"); }
        @Override public void onComplete(String text) { fail("Unexpected terminal callback from reader"); }
    }

    private static String read(String input, int protocol, Progress progress, BooleanSupplier cancelled) throws Exception {
        Method reader = NativeChatClient.class.getDeclaredMethod("readStream", BufferedReader.class,
                int.class, int.class, BooleanSupplier.class, OpenAICompatClient.StreamCallback.class);
        reader.setAccessible(true);
        try (BufferedReader lines = new BufferedReader(new StringReader(input))) {
            return (String) reader.invoke(null, lines, protocol, 1, cancelled, progress);
        }
    }

    @Test
    public void nativeStreamRejectsEmptyMalformedAndLateErrorsButRespectsCancellation() throws Exception {
        for (String input : new String[]{"data: [DONE]\n", CLAUDE + "data: {\"type\":\"error\"}\n",
                CLAUDE + "event: error\n", CLAUDE + "data: {\"delta\":{\"stop_reason\":\"max_tokens\"}}\n",
                CLAUDE + "data: {\"error\":{}}\n", CLAUDE + "data: {\"delta\":"}) {
            Progress state = new Progress();
            try {
                read(input, Service.PROTOCOL_CLAUDE, state, () -> false);
                fail("Accepted incomplete stream");
            } catch (InvocationTargetException e) {
                assertTrue(e.getCause() instanceof IOException);
                assertEquals(input.startsWith(CLAUDE) ? "hello" : null, state.last);
            }
        }
        Progress cancelled = new Progress();
        assertNull(read(CLAUDE + CLAUDE, Service.PROTOCOL_CLAUDE, cancelled, () -> cancelled.last != null));
        assertEquals("hello", cancelled.last);
        assertEquals("hello", read(CLAUDE, Service.PROTOCOL_CLAUDE, new Progress(), () -> false));
    }

    @Test
    public void geminiReturnsOnlyTheAnswerAcrossStreamingAndBlockingResponses() throws Exception {
        Progress progress = new Progress();
        assertEquals("hello", NativeChatClient.parseContent(GEMINI, Service.PROTOCOL_GEMINI));
        assertNull(NativeChatClient.parseContent(GEMINI.replace("\"content\":", "\"finishReason\":\"MAX_TOKENS\",\"content\":"), Service.PROTOCOL_GEMINI));
        assertEquals("hello", read("data: " + GEMINI + "\n\ndata: [DONE]\n", Service.PROTOCOL_GEMINI, progress, () -> false));
        assertEquals(1, progress.thinking);
        assertEquals("hello", progress.last);
    }
}
