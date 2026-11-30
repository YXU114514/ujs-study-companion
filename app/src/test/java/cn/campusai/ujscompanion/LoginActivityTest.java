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

    @Test public void schoolHttpEntryLinksOpenTheSamePathThroughWebVpn() {
        openSchoolPage(browser, PORTAL);
        WebViewClient client = shadowOf(browser).getWebViewClient();
        for (String path : new String[] {"/", "/sso/jziotlogin"}) {
            String entry = "http://jwxt.ujs.edu.cn" + path;
            String proxied = SchoolConfig.PROXY + path;
            assertTrue(entry, client.shouldOverrideUrlLoading(browser, request(entry, true, "GET", true, false)));
            assertEquals(proxied, browser.getUrl());
            assertSchoolPageStaysOpen(browser, proxied);
            openSchoolPage(browser, PROXIED_CAS);
            openSchoolPage(browser, PROXIED_LOGIN);
            openSchoolPage(browser, SchoolConfig.page(SchoolConfig.TIMETABLE));
        }
    }

    @Test public void schoolRedirectToHttpEntryCanContinueViaWebVpn() {
        openSchoolPage(browser, "https://jwxt.ujs.edu.cn/sso/jziotlogin");
        WebViewClient client = shadowOf(browser).getWebViewClient();
        String redirected = "http://jwxt.ujs.edu.cn/sso/jziotlogin";
        assertTrue(client.shouldOverrideUrlLoading(browser, request(redirected, true, "GET", false, true)));
        assertEquals(SchoolConfig.PROXY + "/sso/jziotlogin", browser.getUrl());
        assertSchoolPageStaysOpen(browser, browser.getUrl());
        openSchoolPage(browser, PROXIED_CAS);
    }

    @Test public void schoolHttpEntryRewriteIsLimitedToMainFrameGet() {
        openSchoolPage(browser, PORTAL);
        WebViewClient client = shadowOf(browser).getWebViewClient();
        String entry = "http://jwxt.ujs.edu.cn/sso/jziotlogin";
        RecordingWebView recorded = (RecordingWebView) shadowOf(browser);
        int previousLoads = recorded.loadCalls;
        assertTrue(client.shouldOverrideUrlLoading(browser, request(entry, true, "POST")));
        assertTrue(client.shouldOverrideUrlLoading(browser, request(entry, false)));
        assertTrue(client.shouldOverrideUrlLoading(browser, request("http://jwxt.ujs.edu.cn/xtgl/login_slogin.html", true)));
        assertTrue(client.shouldOverrideUrlLoading(browser, request("http://webvpn.ujs.edu.cn/", true)));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(previousLoads, recorded.loadCalls);
        assertEquals(PORTAL, browser.getUrl());
    }

    @Test public void allThreeOfficialAcademicLoginRoutesStayOpen() {
        openSchoolPage(browser, SchoolConfig.LOGIN_URL);
        openSchoolPage(browser, PROXIED_CAS);
        for (String login : new String[] {
                PROXIED_LOGIN, PROXIED_LOGIN.replace("/http/", "/https/"), DIRECT_LOGIN
        }) {
            openSchoolPage(browser, PORTAL);
            openSchoolPage(browser, SchoolConfig.PROXY + "/");
            openSchoolPage(browser, login);
            openSchoolPage(browser, SchoolConfig.page(SchoolConfig.TIMETABLE));
        }
    }

    @Test public void guidedReadLetsSchoolFinishItsRedirectsAndUserOpenExamsFirst() throws Exception {
        openSchoolPage(browser, PORTAL);
        ((Button) ReflectionHelpers.getField(activity, "readButton")).performClick();
        assertEquals(SchoolConfig.page(SchoolConfig.TIMETABLE), browser.getUrl());
        openSchoolPage(browser, SchoolConfig.PROXY + "/");
        openSchoolPage(browser, PROXIED_LOGIN);
        openSchoolPage(browser, PROXIED_CAS);
        openSchoolPage(browser, SchoolConfig.PROXY + "/sso/jziotlogin");
        openSchoolPage(browser, SchoolConfig.page(SchoolConfig.EXAMS));
        sendCapture(SchoolConfig.EXAMS);
        completeSave();
        assertEquals(Collections.singletonList(SchoolConfig.EXAMS), SyntheticCaptureEngine.acceptedKinds);
        assertEquals(SchoolConfig.page(SchoolConfig.EXAMS), browser.getUrl());
        assertFalse(activity.isFinishing());
    }

    @Test public void nativeCallbacksPassThroughLoginPostsAndFrames() {
        openSchoolPage(browser, SchoolConfig.page(SchoolConfig.TIMETABLE));
        RecordingWebView recorded = (RecordingWebView) shadowOf(browser);
        int previousLoads = recorded.loadCalls;
        WebViewClient client = recorded.getWebViewClient();
        String login = PROXIED_LOGIN + ";jsessionid=test?language=zh_CN";
        for (boolean mainFrame : new boolean[] {true, false}) {
            for (String method : new String[] {"GET", "POST"}) {
                assertNull(client.shouldInterceptRequest(browser, request(login, mainFrame, method)));
            }
        }
        assertFalse(client.shouldOverrideUrlLoading(browser, request(login, false)));
        assertFalse(client.shouldOverrideUrlLoading(browser, login));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(previousLoads, recorded.loadCalls);
        assertEquals(0, recorded.stopCalls);
        assertEquals(SchoolConfig.page(SchoolConfig.TIMETABLE), browser.getUrl());
    }

    @Test public void mainFramePostCanCommitWhenThereWasNoOverrideCallback() {
        String login = PROXIED_LOGIN + ";jsessionid=test?language=zh_CN";
        browser.loadUrl(login);
        assertSchoolPageStaysOpen(browser, login);
    }

    @Test public void onlyExplicitRefreshReloadsTheCurrentLoginPage() {
        String login = PROXIED_LOGIN + ";jsessionid=test?language=zh_CN";
        openSchoolPage(browser, SchoolConfig.PROXY + "/");
        Button refresh = ReflectionHelpers.getField(activity, "refreshPage");
        assertFalse(refresh.isShown());
        openSchoolPage(browser, login);
        assertSchoolPageStaysOpen(browser, login);
        RecordingWebView recorded = (RecordingWebView) shadowOf(browser);
        int previousLoads = recorded.loadCalls;
        assertEquals(0, recorded.getReloadInvocations());
        assertEquals("刷新此页", refresh.getText().toString());
        assertTrue(refresh.isShown());
        assertTrue(refresh.performClick());
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, recorded.getReloadInvocations());
        assertEquals(previousLoads, recorded.loadCalls);
        assertEquals(login, browser.getUrl());
        assertSchoolPageStaysOpen(browser, login);
        openSchoolPage(browser, PROXIED_CAS);
        assertFalse(refresh.isShown());
    }

    @Test public void readButtonOnAcademicLoginExplicitlyRestartsTheQuery() {
        openSchoolPage(browser, PROXIED_LOGIN);
        assertTrue(((Button) ReflectionHelpers.getField(activity, "readButton")).performClick());
        assertEquals(SchoolConfig.page(SchoolConfig.TIMETABLE), browser.getUrl());
    }

    @Test public void popupShowsAcademicLoginUntilTheSchoolClosesIt() {
        openSchoolPage(browser, PORTAL);
        WebView popup = openPopup();
        openSchoolPage(popup, SchoolConfig.PROXY + "/");
        openSchoolPage(popup, DIRECT_LOGIN);
        assertNotEquals(View.VISIBLE, browser.getVisibility());
        assertFalse(shadowOf(popup).wasDestroyCalled());
        assertNotNull(popup.getParent());
        Button refresh = ReflectionHelpers.getField(activity, "refreshPage");
        assertTrue(refresh.isShown());
        assertTrue(refresh.performClick());
        assertEquals(1, shadowOf(popup).getReloadInvocations());
        assertEquals(0, shadowOf(browser).getReloadInvocations());
        openSchoolPage(popup, SchoolConfig.page(SchoolConfig.TIMETABLE));
        shadowOf(popup).getWebChromeClient().onCloseWindow(popup);
        assertTrue(shadowOf(popup).wasDestroyCalled());
        assertEquals(PORTAL, browser.getUrl());
        assertEquals(View.VISIBLE, browser.getVisibility());
        assertFalse(refresh.isShown());
        assertFalse(activity.isFinishing());
    }

    @Test public void guidedSaveFinishingOnNewDocumentLeavesSchoolNavigationAlone() throws Exception {
        startGuidedTimetableSave();
        String entry = SchoolConfig.PROXY + "/sso/jziotlogin";
        openSchoolPage(browser, entry);
        completeSave();
        assertEquals(entry, browser.getUrl());
        assertEquals(Collections.singletonList(SchoolConfig.TIMETABLE), SyntheticCaptureEngine.acceptedKinds);
        assertEquals(1, RecordingScheduler.scheduleCalls);
        assertFalse(activity.isFinishing());
    }

    @Test public void guidedSaveFinishingAfterPopupOpensLeavesNewWindowAlone() throws Exception {
        startGuidedTimetableSave();
        WebView popup = openPopup();
        // A popup can become active before its first navigation callback arrives.
        RecordingWebView recorded = (RecordingWebView) shadowOf(popup);
        int previousLoads = recorded.loadCalls;
        completeSave();
        assertEquals(previousLoads, recorded.loadCalls);
        assertEquals(SchoolConfig.page(SchoolConfig.TIMETABLE), browser.getUrl());
        assertEquals(View.VISIBLE, popup.getVisibility());
        assertEquals(Collections.singletonList(SchoolConfig.TIMETABLE), SyntheticCaptureEngine.acceptedKinds);
        assertEquals(1, RecordingScheduler.scheduleCalls);
        assertFalse(activity.isFinishing());
    }

    private void startGuidedTimetableSave() throws Exception {
        openSchoolPage(browser, PORTAL);
        assertTrue(((Button) ReflectionHelpers.getField(activity, "readButton")).performClick());
        sendCapture(SchoolConfig.TIMETABLE);
        assertEquals(1, saves.tasks.size());
    }

    private WebView openPopup() {
        WebView.WebViewTransport transport = browser.new WebViewTransport();
        Message message = new Handler(Looper.getMainLooper()).obtainMessage(0, transport);
        assertTrue(shadowOf(browser).getWebChromeClient().onCreateWindow(browser, false, true, message));
        WebView popup = transport.getWebView();
        assertNotNull(popup);
        return popup;
    }

    private void openSchoolPage(WebView view, String url) {
        WebViewClient client = shadowOf(view).getWebViewClient();
        assertFalse(url, client.shouldOverrideUrlLoading(view, request(url, true)));
        assertFalse(url, client.shouldOverrideUrlLoading(view, url));
        view.loadUrl(url);
        assertSchoolPageStaysOpen(view, url);
    }

    private void assertSchoolPageStaysOpen(WebView view, String url) {
        RecordingWebView recorded = (RecordingWebView) shadowOf(view);
        int previousLoads = recorded.loadCalls;
        int previousReloads = recorded.getReloadInvocations();
        WebViewClient client = recorded.getWebViewClient();
        client.onPageStarted(view, url, null);
        assertEquals(url, 1f, view.getAlpha(), 0f);
        client.onPageCommitVisible(view, url);
        client.onPageFinished(view, url);
        shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.SECONDS);
        assertEquals(url, view.getUrl());
        assertEquals(url, previousLoads, recorded.loadCalls);
        assertEquals(url, previousReloads, recorded.getReloadInvocations());
        assertEquals(url, 0, recorded.stopCalls);
        assertEquals(url, View.VISIBLE, view.getVisibility());
        assertEquals(url, 1f, view.getAlpha(), 0f);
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
        return request(url, mainFrame, method, false, "GET".equals(method));
    }

    private static WebResourceRequest request(String url, boolean mainFrame, String method,
            boolean gesture, boolean redirect) {
        return new WebResourceRequest() {
            @Override public Uri getUrl() { return Uri.parse(url); }
            @Override public boolean isForMainFrame() { return mainFrame; }
            @Override public boolean isRedirect() { return redirect; }
            @Override public boolean hasGesture() { return gesture; }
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
