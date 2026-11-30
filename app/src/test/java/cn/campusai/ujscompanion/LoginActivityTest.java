package cn.campusai.ujscompanion;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.view.View;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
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
import org.robolectric.shadows.ShadowWebView;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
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
        LoginActivityTest.RecordingWebView.class,
        LoginActivityTest.SyntheticCaptureEngine.class,
        LoginActivityTest.RecordingScheduler.class
})
@LooperMode(LooperMode.Mode.PAUSED)
public class LoginActivityTest {
    private static final String PORTAL = SchoolConfig.ORIGIN + "/";
    private static final String PROXIED_LOGIN = SchoolConfig.PROXY + "/xtgl/login_slogin.html";
    private static final String DIRECT_LOGIN = "https://jwxt.ujs.edu.cn/xtgl/login_slogin.html";
    private static final String PROXIED_CAS = SchoolConfig.ORIGIN
            + "/https/77726476706e69737468656265737421e0f6528f69256243300d8db9d6562d/cas/login";
    private ActivityController<LoginActivity> controller;
    private LoginActivity activity;
    private WebView browser;
    private RecordingExecutor saves;

    @Before public void setup() {
        SyntheticCaptureEngine.acceptedKinds.clear();
        RecordingScheduler.scheduleCalls = 0;
        controller = Robolectric.buildActivity(LoginActivity.class).create().start().resume().visible();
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

    @Test public void blocksAllThreeAcademicLoginRoutesAndReturnsToPortalOnlyOnce() {
        finishPage(PORTAL);
        ((Button) ReflectionHelpers.getField(activity, "readButton")).performClick();
        RecordingWebView recorded = (RecordingWebView) shadowOf(browser);
        int previousLoads = recorded.loadCalls;
        WebViewClient client = recorded.getWebViewClient();

        for (String login : new String[] {
                PROXIED_LOGIN, PROXIED_LOGIN.replace("/http/", "/https/"), DIRECT_LOGIN
        }) {
            assertTrue(login, client.shouldOverrideUrlLoading(browser, request(login, true)));
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(PORTAL, recorded.getLastLoadedUrl());
            client.onPageFinished(browser, PORTAL);
            assertEquals(previousLoads + 1, recorded.loadCalls);
        }
        assertEquals(0, recorded.getReloadInvocations());
        assertEquals(0, (int) ReflectionHelpers.getField(activity, "phase"));
    }

    @Test public void blocksLegacyNavigationWithoutReplacingAnUnknownFrame() {
        RecordingWebView recorded = (RecordingWebView) shadowOf(browser);
        int previousLoads = recorded.loadCalls;
        WebViewClient client = recorded.getWebViewClient();
        assertTrue(client.shouldOverrideUrlLoading(browser, DIRECT_LOGIN + "?language=zh_CN"));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(previousLoads, recorded.loadCalls);
        assertEquals(SchoolConfig.LOGIN_URL, browser.getUrl());
    }

    @Test public void cancelsLoginInASubframeWhileKeepingTheTimetableOpen() {
        finishPage(PORTAL);
        ((Button) ReflectionHelpers.getField(activity, "readButton")).performClick();
        RecordingWebView recorded = (RecordingWebView) shadowOf(browser);
        int previousLoads = recorded.loadCalls;

        assertTrue(recorded.getWebViewClient().shouldOverrideUrlLoading(browser, request(PROXIED_LOGIN, false)));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(previousLoads, recorded.loadCalls);
        assertEquals(0, recorded.stopCalls);
        assertEquals(View.VISIBLE, browser.getVisibility());
        assertEquals(SchoolConfig.page(SchoolConfig.TIMETABLE), browser.getUrl());
        assertEquals(1, (int) ReflectionHelpers.getField(activity, "phase"));
    }

    @Test public void loginRequestsReturnNoContentForMainFrameAndEmbeddedPost() {
        String original = SchoolConfig.page(SchoolConfig.EXAMS);
        finishPage(original);
        RecordingWebView recorded = (RecordingWebView) shadowOf(browser);
        int previousLoads = recorded.loadCalls;
        WebViewClient client = recorded.getWebViewClient();
        for (boolean mainFrame : new boolean[] {true, false}) {
            WebResourceResponse response = client.shouldInterceptRequest(browser,
                    request(PROXIED_LOGIN + ";jsessionid=test?language=zh_CN", mainFrame, "POST"));
            assertNotNull(response);
            assertEquals(204, response.getStatusCode());
            assertNull(response.getData());
        }
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(previousLoads, recorded.loadCalls);
        assertEquals(0, recorded.stopCalls);
        assertEquals(1f, browser.getAlpha(), 0f);
        assertEquals(original, browser.getUrl());
    }

    @Test public void postWithNoOverrideCallbackStopsAndHidesLoginUntilPortalCommits() {
        RecordingWebView recorded = (RecordingWebView) shadowOf(browser);
        WebViewClient client = recorded.getWebViewClient();
        browser.loadUrl(PROXIED_LOGIN);
        client.onPageStarted(browser, PROXIED_LOGIN, null);
        assertTrue(recorded.stopCalls > 0);
        assertEquals(0f, browser.getAlpha(), 0f);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(PORTAL, recorded.getLastLoadedUrl());
        assertEquals(0, recorded.getReloadInvocations());

        client.onPageCommitVisible(browser, PROXIED_LOGIN);
        client.onPageFinished(browser, PROXIED_LOGIN);
        assertEquals(0f, browser.getAlpha(), 0f);
        client.onPageStarted(browser, PORTAL, null);
        client.onPageCommitVisible(browser, PORTAL);
        client.onPageFinished(browser, PORTAL);
        assertEquals(1f, browser.getAlpha(), 0f);
        assertEquals(View.VISIBLE, browser.getVisibility());
    }

    @Test public void blockedPopupClosesAndRevealsTheOriginalPage() {
        String original = SchoolConfig.page(SchoolConfig.EXAMS);
        finishPage(original);
        WebView.WebViewTransport transport = browser.new WebViewTransport();
        Message message = new Handler(Looper.getMainLooper()).obtainMessage(0, transport);
        assertTrue(shadowOf(browser).getWebChromeClient().onCreateWindow(browser, false, true, message));
        WebView popup = transport.getWebView();
        assertNotNull(popup);
        assertNotEquals(View.VISIBLE, browser.getVisibility());
        assertTrue(shadowOf(popup).getWebViewClient().shouldOverrideUrlLoading(popup, request(DIRECT_LOGIN, true)));
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(shadowOf(popup).wasDestroyCalled());
        assertNull(popup.getParent());
        assertEquals(original, browser.getUrl());
        assertEquals(View.VISIBLE, browser.getVisibility());
        assertFalse(activity.isFinishing());
    }

    @Test public void allowsSchoolAuthenticationPortalTimetableAndExams() {
        WebViewClient client = shadowOf(browser).getWebViewClient();
        for (String url : new String[] {
                SchoolConfig.LOGIN_URL, PROXIED_CAS, PORTAL,
                SchoolConfig.page(SchoolConfig.TIMETABLE), SchoolConfig.page(SchoolConfig.EXAMS)
        }) {
            assertFalse(url, client.shouldOverrideUrlLoading(browser, request(url, true)));
            assertFalse(url, client.shouldOverrideUrlLoading(browser, url));
            assertNull(url, client.shouldInterceptRequest(browser, request(url, true)));
        }
    }

    private static WebResourceRequest request(String url, boolean mainFrame) {
        return request(url, mainFrame, "GET");
    }

    private static WebResourceRequest request(String url, boolean mainFrame, String method) {
        return new WebResourceRequest() {
            @Override public Uri getUrl() { return Uri.parse(url); }
            @Override public boolean isForMainFrame() { return mainFrame; }
            @Override public boolean isRedirect() { return "GET".equals(method); }
            @Override public boolean hasGesture() { return false; }
            @Override public String getMethod() { return method; }
            @Override public Map<String, String> getRequestHeaders() { return Collections.emptyMap(); }
        };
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
    @Implements(WebView.class)
    public static class RecordingWebView extends ShadowWebView {
        int loadCalls, stopCalls;

        @Override @Implementation protected void loadUrl(String url, Map<String, String> headers) {
            loadCalls++;
            super.loadUrl(url, headers);
        }

        @Implementation protected void stopLoading() { stopCalls++; }
    }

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
