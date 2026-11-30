package cn.campusai.ujscompanion;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.webkit.WebView;
import android.widget.Button;

import androidx.webkit.ScriptHandler;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.ClassParameter.from;

/** Login navigation against a simulated WebView; never contacts a school service. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, instrumentedPackages = {"androidx.webkit",
        "cn.campusai.ujscompanion.SyncEngine", "cn.campusai.ujscompanion.SyncScheduler"}, shadows = {
        LoginActivityTest.SupportedWebViewFeatures.class,
        LoginActivityTest.PassiveWebViewBridge.class,
        LoginActivityTest.SyntheticCaptureEngine.class,
        LoginActivityTest.RecordingScheduler.class
})
@LooperMode(LooperMode.Mode.PAUSED)
public class LoginActivityTest {
    private ActivityController<LoginActivity> controller;
    private LoginActivity activity;
    private WebView browser;
    private RecordingExecutor saves;

    @Before public void setup() {
        SyntheticCaptureEngine.acceptedKinds.clear();
        RecordingScheduler.scheduleCalls = 0;
        controller = Robolectric.buildActivity(LoginActivity.class).create().start().resume();
        activity = controller.get();
        List<WebView> windows = ReflectionHelpers.getField(activity, "windows");
        assertEquals("The login window should be available", 1, windows.size());
        browser = windows.get(0);
        ExecutorService original = ReflectionHelpers.getField(activity, "executor");
        original.shutdownNow();
        saves = new RecordingExecutor();
        ReflectionHelpers.setField(activity, "executor", saves);
    }

    @After public void cleanup() {
        if (controller != null) controller.pause().stop().destroy();
    }

    private void finishPage(String url) {
        browser.loadUrl(url);
        shadowOf(browser).getWebViewClient().onPageFinished(browser, url);
    }

    @Test public void loginAndRepeatedPortalLoadsDoNotOpenTeachingSystem() {
        assertEquals(SchoolConfig.LOGIN_URL, shadowOf(browser).getLastLoadedUrl());
        finishPage(SchoolConfig.LOGIN_URL);
        assertEquals(SchoolConfig.LOGIN_URL, shadowOf(browser).getLastLoadedUrl());

        String portal = SchoolConfig.ORIGIN + "/";
        for (int reload = 0; reload < 5; reload++) {
            finishPage(portal);
            assertEquals("Portal loading must not start a query", portal,
                    shadowOf(browser).getLastLoadedUrl());
        }
        assertEquals(0, (int) ReflectionHelpers.getField(activity, "phase"));
    }

    @Test public void readButtonExplicitlyStartsTimetableQuery() {
        finishPage(SchoolConfig.ORIGIN + "/");
        Button read = ReflectionHelpers.getField(activity, "readButton");
        assertTrue(read.performClick());
        assertEquals(SchoolConfig.page(SchoolConfig.TIMETABLE),
                shadowOf(browser).getLastLoadedUrl());
        assertEquals(1, (int) ReflectionHelpers.getField(activity, "phase"));
    }

    @Test public void repeatedAcademicLoginReturnsToPortalAndStopsGuidedReading() {
        finishPage(SchoolConfig.ORIGIN + "/");
        ((Button) ReflectionHelpers.getField(activity, "readButton")).performClick();
        String login = SchoolConfig.PROXY + "/xtgl/login_slogin.html";
        browser.loadUrl(login);
        // Simulate positive DOM probes from two successive document loads.
        ReflectionHelpers.callInstanceMethod(activity, "recoverAcademicLogin", from(WebView.class, browser));
        assertEquals(login, shadowOf(browser).getLastLoadedUrl());
        assertEquals(1, (int) ReflectionHelpers.getField(activity, "phase"));
        ReflectionHelpers.callInstanceMethod(activity, "recoverAcademicLogin", from(WebView.class, browser));
        assertEquals(SchoolConfig.ORIGIN + "/", shadowOf(browser).getLastLoadedUrl());
        finishPage(SchoolConfig.ORIGIN + "/");
        assertEquals(SchoolConfig.ORIGIN + "/", shadowOf(browser).getLastLoadedUrl());
        assertEquals(0, (int) ReflectionHelpers.getField(activity, "phase"));
        browser.loadUrl(login);
        ReflectionHelpers.callInstanceMethod(activity, "recoverAcademicLogin", from(WebView.class, browser));
        assertEquals("No redirect loop if the website keeps returning the login page",
                login, shadowOf(browser).getLastLoadedUrl());
    }

    @Test public void manualExamPageCanBeSavedBeforeTimetableWithoutLeavingPage() throws Exception {
        assertManualCaptureStaysOnPage(SchoolConfig.EXAMS);
    }

    @Test public void manualTimetableSaveDoesNotStartExamReading() throws Exception {
        assertManualCaptureStaysOnPage(SchoolConfig.TIMETABLE);
    }

    @Test public void explicitlyRequestedReadingContinuesFromTimetableToExams() throws Exception {
        finishPage(SchoolConfig.ORIGIN + "/");
        ((Button) ReflectionHelpers.getField(activity, "readButton")).performClick();
        sendCapture(SchoolConfig.TIMETABLE);
        completeSave();

        assertEquals(Collections.singletonList(SchoolConfig.TIMETABLE), SyntheticCaptureEngine.acceptedKinds);
        assertEquals(SchoolConfig.page(SchoolConfig.EXAMS), shadowOf(browser).getLastLoadedUrl());
        assertEquals(2, (int) ReflectionHelpers.getField(activity, "phase"));
        assertFalse(activity.isFinishing());

        sendCapture(SchoolConfig.EXAMS);
        completeSave();

        assertEquals(2, SyntheticCaptureEngine.acceptedKinds.size());
        assertEquals(SchoolConfig.EXAMS, SyntheticCaptureEngine.acceptedKinds.get(1));
        assertEquals(1, RecordingScheduler.scheduleCalls);
        assertEquals(Activity.RESULT_OK, shadowOf(activity).getResultCode());
        assertTrue(activity.isFinishing());
        Intent destination = shadowOf(activity).getNextStartedActivity();
        assertNotNull(destination);
        assertEquals(MainActivity.class.getName(), destination.getComponent().getClassName());
    }

    @Test public void readButtonWhileStillAtLoginLeavesAuthenticationInPlace() {
        finishPage(SchoolConfig.LOGIN_URL);
        ((Button) ReflectionHelpers.getField(activity, "readButton")).performClick();
        assertEquals(SchoolConfig.LOGIN_URL, shadowOf(browser).getLastLoadedUrl());
        assertEquals(0, (int) ReflectionHelpers.getField(activity, "phase"));
    }

    private void assertManualCaptureStaysOnPage(String kind) throws Exception {
        String page = SchoolConfig.page(kind);
        finishPage(page);
        assertEquals("Manual navigation should remain on the selected page", page,
                shadowOf(browser).getLastLoadedUrl());
        sendCapture(kind);

        assertEquals("Manual queries must reach the save queue regardless of order", 1, saves.tasks.size());
        assertTrue((boolean) ReflectionHelpers.getField(activity, "accepting"));
        assertFalse(((Button) ReflectionHelpers.getField(activity, "readButton")).isEnabled());
        completeSave();

        assertEquals(Collections.singletonList(kind), SyntheticCaptureEngine.acceptedKinds);
        assertEquals(1, RecordingScheduler.scheduleCalls);
        assertFalse((boolean) ReflectionHelpers.getField(activity, "accepting"));
        assertTrue(((Button) ReflectionHelpers.getField(activity, "readButton")).isEnabled());
        assertEquals(0, (int) ReflectionHelpers.getField(activity, "phase"));
        assertEquals(page, shadowOf(browser).getLastLoadedUrl());
        assertFalse(activity.isFinishing());
        assertNull(shadowOf(activity).getNextStartedActivity());
        assertEquals(Activity.RESULT_OK, shadowOf(activity).getResultCode());
    }

    private void sendCapture(String kind) throws Exception {
        String page = SchoolConfig.page(kind);
        JSONObject data = SchoolConfig.EXAMS.equals(kind)
                ? new JSONObject().put("items", new JSONArray()).put("totalCount", 0)
                    .put("totalResult", 0).put("totalPage", 1)
                : new JSONObject().put("kbList", new JSONArray()).put("sjkList", new JSONArray());
        JSONObject capture = new JSONObject().put("kind", kind).put("page", page)
                .put("url", SchoolConfig.PROXY + SchoolConfig.endpoint(kind)
                        + (SchoolConfig.EXAMS.equals(kind) ? "?doType=query" : ""))
                .put("body", "xnm=2026&xqm=3").put("headers", new JSONObject())
                .put("userAgent", "Synthetic WebView test").put("data", data);

        ReflectionHelpers.callInstanceMethod(activity, "receive", from(WebView.class, browser),
                from(String.class, capture.toString()));
    }

    private void completeSave() {
        assertEquals("Exactly one capture should be pending", 1, saves.tasks.size());
        saves.tasks.remove(0).run();
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** Keep the actual Activity navigation while replacing unavailable browser glue. */
    @Implements(value = WebViewFeature.class, isInAndroidSdk = false)
    public static class SupportedWebViewFeatures {
        @Implementation public static boolean isFeatureSupported(String feature) { return true; }
    }

    @Implements(value = WebViewCompat.class, isInAndroidSdk = false)
    public static class PassiveWebViewBridge {
        @Implementation public static void addWebMessageListener(WebView view, String name,
                Set<String> origins, WebViewCompat.WebMessageListener listener) { }

        @Implementation public static ScriptHandler addDocumentStartJavaScript(WebView view,
                String script, Set<String> origins) { return null; }
    }

    /** Supply successful persistence so navigation can be tested without account data or network. */
    @Implements(value = SyncEngine.class, isInAndroidSdk = false)
    public static class SyntheticCaptureEngine {
        static final List<String> acceptedKinds = new ArrayList<>();
        @Implementation public static AppStore.Change acceptCaptured(Context context, JSONObject capture) {
            acceptedKinds.add(capture.optString("kind"));
            return new AppStore.Change(true, false, 0, 0);
        }
    }

    @Implements(value = SyncScheduler.class, isInAndroidSdk = false)
    public static class RecordingScheduler {
        static int scheduleCalls;
        @Implementation public static void schedule(Context context) { scheduleCalls++; }
    }

    /** Complete saves explicitly so both pending and successful UI states can be checked. */
    private static final class RecordingExecutor extends AbstractExecutorService {
        final List<Runnable> tasks = new ArrayList<>();
        private boolean shutdown;
        @Override public void execute(Runnable task) { tasks.add(task); }
        @Override public void shutdown() { shutdown = true; }
        @Override public List<Runnable> shutdownNow() { shutdown = true; tasks.clear(); return Collections.emptyList(); }
        @Override public boolean isShutdown() { return shutdown; }
        @Override public boolean isTerminated() { return shutdown; }
        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return shutdown; }
    }
}
