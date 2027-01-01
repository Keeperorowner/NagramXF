package org.telegram.ui;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.Looper;
import android.util.Log;

import org.junit.runner.Description;
import org.junit.runner.JUnitCore;
import org.junit.runner.Request;
import org.junit.runner.Result;
import org.junit.runner.notification.Failure;
import org.junit.runner.notification.RunListener;

import java.util.Comparator;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Launch JUnit on the platform instrumentation thread without changing the minified app's runtime. */
public final class CanaryInstrumentation extends Instrumentation {
    private final CompletableFuture<LaunchActivity> resumed = new CompletableFuture<>();

    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        if (arguments == null || !"true".equals(arguments.getString("freshAvd"))) {
            finish(Activity.RESULT_CANCELED, status("Fresh test AVD required"));
            return;
        }
        checkpoint("runner created");
        start();
    }

    void checkpoint(String text) {
        Log.i("CanaryDevice", text);
        sendStatus(2, status(text));
    }

    @Override
    public void callApplicationOnCreate(Application app) {
        checkpoint("application starting");
        super.callApplicationOnCreate(app);
        checkpoint("application initialized");
    }

    @Override
    public void callActivityOnResume(Activity activity) {
        super.callActivityOnResume(activity);
        if (activity instanceof LaunchActivity host) {
            if (!resumed.isDone()) {
                host.getWindow().getDecorView().post(() -> resumed.complete(host));
            } else {
                CanaryRegressionTest.onHostResumed(host);
            }
        }
    }

    LaunchActivity launch() throws Exception {
        checkpoint("launch requested");
        getTargetContext().startActivity(new Intent(getTargetContext(), LaunchActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        LaunchActivity host = resumed.get(60, TimeUnit.SECONDS);
        checkpoint("launch resumed");
        return host;
    }

    private static String stack(Thread thread) {
        StringBuilder text = new StringBuilder(thread.getName()).append(' ').append(thread.getState());
        for (StackTraceElement frame : thread.getStackTrace()) text.append("\n  at ").append(frame);
        return text.toString();
    }

    private static Bundle status(String text) {
        Bundle result = new Bundle();
        result.putString(REPORT_KEY_STREAMRESULT, text);
        return result;
    }

    private static int priority(Description test) {
        if (test.getTestClass() == ChatGestureTest.class) {
            // JUnit sorts the entire suite as well as its methods.
            String name = test.getMethodName();
            if (name == null || name.startsWith("selectionIcons") || name.startsWith("album")) return 5;
            if (name.startsWith("ordinaryLongPress")) return 6;
            return 7;
        }
        if ("selectedMessageCountFitsStandardActionsAcrossWidths".equals(test.getMethodName())) return -2;
        if ("replacementTabsFitOnFirstLayoutAndScrollOnlyWhenNarrow".equals(test.getMethodName())) return -1;
        if ("videoSeparatorsStayDarkWhileOrdinaryMenusFollowTheme".equals(test.getMethodName())) return 0;
        if ("automaticSavingOffersAllQualitiesAndFixedPresetsResolveTheirDocuments".equals(test.getMethodName())) return 1;
        if ("downloadQualityRowsReturnTheirOwnDocumentsWhenThePlaybackPresetDiffers".equals(test.getMethodName())) return 2;
        if ("reeditingAnArticleKeepsUncommittedTextLocalAndSurvivesMessageRebind".equals(test.getMethodName())) return 4;
        return 3;
    }

    @Override
    public void onStart() {
        Thread runner = Thread.currentThread();
        ScheduledExecutorService diagnostics = Executors.newSingleThreadScheduledExecutor();
        try {
            checkpoint("runner started");
            diagnostics.scheduleAtFixedRate(() -> checkpoint(stack(runner) + "\n" + stack(Looper.getMainLooper().getThread())),
                    40, 60, TimeUnit.SECONDS);
            // Wait for application startup, not for an animated main queue to become idle.
            runOnMainSync(() -> checkpoint("main queue ready"));
            CanaryRegressionTest.instrumentation = this;
            JUnitCore core = new JUnitCore();
            core.addListener(new RunListener() {
                @Override public void testStarted(Description test) {
                    sendStatus(1, status("START " + test.getMethodName()));
                }
                @Override public void testFailure(Failure failure) {
                    sendStatus(-2, status("FAIL " + failure.getDescription() + "\n" + failure.getTrace()));
                }
                @Override public void testFinished(Description test) {
                    sendStatus(0, status("END " + test.getMethodName()));
                }
            });
            Result result;
            try {
                // Every suite shares the same checked, empty host. Keep it alive until all views detach.
                CanaryRegressionTest.start();
                result = core.run(Request.classes(CanaryRegressionTest.class, AiHistoryPortTest.class,
                        OpenAICompatPortTest.class, NativeStreamPortTest.class, FeedPortTest.class,
                        SwipePortTest.class, PillPortTest.class, AiEndpointPortTest.class,
                        DialogListPortTest.class, LocalPinSyncPortTest.class, RichTranslationPortTest.class,
                        FrameCopyPortTest.class, SaveFeedbackPortTest.class, MentionQueryPortTest.class,
                        Upstream135PortTest.class, SelectionCombinePortTest.class, AiServiceProbePortTest.class,
                        RangeArchivePortTest.class, ChatGestureTest.class)
                        .sortWith(Comparator.comparingInt(CanaryInstrumentation::priority)));
            } finally {
                CanaryRegressionTest.finish();
            }
            boolean ok = result.wasSuccessful() && result.getIgnoreCount() == 0 && result.getAssumptionFailureCount() == 0;
            String summary = ok ? "OK (" + result.getRunCount() + " tests)" : "FAILED: run=" + result.getRunCount()
                    + " failed=" + result.getFailureCount() + " ignored=" + result.getIgnoreCount()
                    + " assumptions=" + result.getAssumptionFailureCount();
            finish(ok ? Activity.RESULT_OK : Activity.RESULT_CANCELED, status(summary));
        } catch (Throwable error) {
            finish(Activity.RESULT_CANCELED, status("Runner error: " + Log.getStackTraceString(error)));
        } finally {
            diagnostics.shutdownNow();
        }
    }
}
