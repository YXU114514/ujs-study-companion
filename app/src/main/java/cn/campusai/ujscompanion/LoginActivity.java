package cn.campusai.ujscompanion;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Message;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** School-owned login, with optional locally encrypted credentials and user-controlled reading. */
public final class LoginActivity extends Activity {
    private final List<WebView> windows = new ArrayList<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private FrameLayout browserArea;
    private TextView status;
    private ProgressBar progress;
    private String script;
    private int phase; // 0: manual browsing; 1/2: explicitly requested timetable/exams reading.
    private int automaticAttempts;
    private boolean accepting, destroyed;
    private Button portalRetry;
    private long documentGeneration, fillRequest;
    private boolean returnedToPortal;
    private Button readButton;
    private final int ink = Color.rgb(30, 60, 53);

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setStatusBarColor(Color.rgb(230, 248, 239));
        getWindow().setNavigationBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(Color.WHITE);
        layout.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(), insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(12), dp(6), dp(12), dp(6));
        toolbar.setBackgroundColor(Color.rgb(230, 248, 239));
        Button back = new Button(this);
        back.setText("返回");
        back.setOnClickListener(view -> finish());
        toolbar.addView(back, new LinearLayout.LayoutParams(dp(64), dp(48)));
        TextView title = new TextView(this);
        title.setText("学校登录"); title.setTextSize(18); title.setTextColor(ink);
        title.setPadding(dp(12), 0, 0, 0);
        toolbar.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1));
        Button accountButton = new Button(this);
        accountButton.setText("账号");
        accountButton.setContentDescription("记住或清除学校账号密码");
        accountButton.setOnClickListener(view -> showSavedLogin());
        toolbar.addView(accountButton, new LinearLayout.LayoutParams(dp(64), dp(48)));
        readButton = new Button(this);
        readButton.setText("读取");
        readButton.setOnClickListener(view -> {
            if (accepting || active() == null) return;
            String url = active().getUrl();
            if (url == null || SchoolConfig.LOGIN_URL.equals(url) || LoginAutofill.supports(url)) {
                showStatus("请先在学校网页完成登录，进入门户后再点“读取”。");
                return;
            }
            returnedToPortal = false;
            documentGeneration++;
            automaticAttempts = 0;
            if (phase == 0) phase = 1;
            showStatus("正在读取" + SchoolConfig.label(phase == 2 ? SchoolConfig.EXAMS : SchoolConfig.TIMETABLE) + "…");
            active().loadUrl(SchoolConfig.page(phase == 2 ? SchoolConfig.EXAMS : SchoolConfig.TIMETABLE));
        });
        toolbar.addView(readButton, new LinearLayout.LayoutParams(dp(64), dp(48)));
        layout.addView(toolbar);
        status = new TextView(this);
        status.setTextColor(ink); status.setTextSize(14);
        status.setPadding(dp(18), dp(12), dp(18), dp(12));
        status.setText("请在学校网页中登录，登录后可自行浏览门户。点“账号”可记住密码；需要获取课表和考试时，再点“读取”。");
        layout.addView(status);
        portalRetry = new Button(this);
        portalRetry.setText("重新打开学校门户");
        portalRetry.setVisibility(View.GONE);
        portalRetry.setOnClickListener(v -> {
            WebView current = active();
            if (current == null) return;
            portalRetry.setVisibility(View.GONE);
            current.loadUrl(SchoolConfig.ORIGIN + "/");
        });
        layout.addView(portalRetry);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        layout.addView(progress, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));
        browserArea = new FrameLayout(this);
        layout.addView(browserArea, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(layout);
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) || !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            showStatus("当前 Android System WebView 版本过旧，请更新后重新打开学校登录。");
            readButton.setEnabled(false);
            return;
        }
        try (InputStream input = getAssets().open("capture.js"); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            for (int count; (count = input.read(buffer)) != -1;) out.write(buffer, 0, count);
            script = new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception error) {
            showStatus("无法加载学校读取组件，请重新安装应用。");
            readButton.setEnabled(false);
            return;
        }
        createWindow().loadUrl(SchoolConfig.LOGIN_URL);
    }

    private WebView createWindow() {
        WebView view = new WebView(this);
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setSupportMultipleWindows(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        if (Build.VERSION.SDK_INT >= 26) settings.setSafeBrowsingEnabled(true);
        CookieManager manager = CookieManager.getInstance();
        manager.setAcceptCookie(true);
        manager.setAcceptThirdPartyCookies(view, true);
        WebViewCompat.addWebMessageListener(view, "UjsCapture", Collections.singleton(SchoolConfig.ORIGIN),
            (webView, message, sourceOrigin, isMainFrame, replyProxy) -> {
                if (!isMainFrame || !SchoolConfig.ORIGIN.equals(sourceOrigin.toString())) return;
                String text = message.getData();
                if (text != null && text.length() <= 4 * 1024 * 1024) receive(webView, text);
            });
        WebViewCompat.addDocumentStartJavaScript(view, script, Collections.singleton(SchoolConfig.ORIGIN));
        view.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView current, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (AcademicLoginRecovery.isAcademicLoginUrl(url)) {
                    if (request.isForMainFrame()) blockAcademicLogin(current, false);
                    return true;
                }
                if (current == active() && request.isForMainFrame() && request.hasGesture()
                        && !request.isRedirect()) returnedToPortal = false;
                return !allowNavigation(request.getUrl());
            }
            @Override public boolean shouldOverrideUrlLoading(WebView current, String url) {
                // This legacy callback cannot distinguish a subframe from a top-level link.
                return AcademicLoginRecovery.isAcademicLoginUrl(url) || !allowNavigation(Uri.parse(url));
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView current, WebResourceRequest request) {
                if (AcademicLoginRecovery.isAcademicLoginUrl(request.getUrl().toString())) {
                    return new WebResourceResponse("text/plain", "UTF-8", 204, "No Content",
                            Collections.singletonMap("Cache-Control", "no-store"), null);
                }
                return null;
            }
            @Override public void onPageStarted(WebView current, String url, android.graphics.Bitmap favicon) {
                if (AcademicLoginRecovery.isAcademicLoginUrl(url)) {
                    blockAcademicLogin(current, true);
                    return;
                }
                if (current == active()) documentGeneration++;
            }
            @Override public void onPageCommitVisible(WebView current, String url) {
                if (destroyed || url == null || !url.equals(current.getUrl())) return;
                if (AcademicLoginRecovery.isAcademicLoginUrl(url)) {
                    blockAcademicLogin(current, true);
                    return;
                }
                current.setAlpha(1f);
                if (current == active()) portalRetry.setVisibility(View.GONE);
            }
            @Override public void onPageFinished(WebView current, String url) {
                if (!isCurrentDocument(current, url, documentGeneration) || accepting
                        || AcademicLoginRecovery.isAcademicLoginUrl(url)) return;
                onSchoolPageReady(current, url);
            }
            @Override public void onReceivedSslError(WebView current, SslErrorHandler handler, SslError error) {
                handler.cancel();
                showStatus("学校连接证书验证失败，已停止连接。请稍后重试。");
            }
        });
        view.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView current, int value) {
                if (current == active()) { progress.setProgress(value); progress.setVisibility(value == 100 ? View.INVISIBLE : View.VISIBLE); }
            }
            @Override public boolean onCreateWindow(WebView current, boolean dialog, boolean gesture, Message result) {
                if (destroyed || windows.size() >= 5) return false;
                WebView child = createWindow();
                ((WebView.WebViewTransport) result.obj).setWebView(child);
                result.sendToTarget();
                return true;
            }
            @Override public void onCloseWindow(WebView current) { closeWindow(current); }
            @Override public void onPermissionRequest(PermissionRequest request) { request.deny(); }
        });
        if (active() != null) active().setVisibility(View.GONE);
        windows.add(view);
        browserArea.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return view;
    }

    private boolean isCurrentDocument(WebView view, String url, long generation) {
        return !destroyed && !isFinishing() && view == active() && url != null
                && url.equals(view.getUrl()) && generation == documentGeneration;
    }

    private void blockAcademicLogin(WebView current, boolean started) {
        if (destroyed || isFinishing() || !windows.contains(current)) return;
        if (started) {
            // The main-frame start callback also covers navigations missing from shouldOverride.
            current.setAlpha(0f);
            current.stopLoading();
        }
        if (current != active()) return;
        phase = 0;
        automaticAttempts = 0;
        documentGeneration++;
        fillRequest++;
        if (windows.size() > 1) {
            current.setVisibility(View.INVISIBLE);
            showStatus("已拦截教务独立登录页，返回原页面。");
            new android.os.Handler(getMainLooper()).post(() -> {
                if (!destroyed && windows.contains(current)) closeWindow(current);
            });
        } else if (!returnedToPortal) {
            returnedToPortal = true;
            showStatus("已拦截教务独立登录页，正在返回学校门户。");
            current.loadUrl(SchoolConfig.ORIGIN + "/");
        } else {
            showStatus("已拦截教务独立登录页，可从学校门户重新进入。");
            portalRetry.setVisibility(View.VISIBLE);
        }
    }

    private void onSchoolPageReady(WebView current, String url) {
        if (LoginAutofill.supports(url)) {
            fillSavedLogin(current, false);
            return;
        }
        Uri address = Uri.parse(url);
        String path = address.getPath() == null ? "" : address.getPath();
        if (isLogin(path) || !SchoolConfig.ORIGIN.equals(address.getScheme() + "://" + address.getHost())) return;
        if (phase == 0) {
            showStatus(returnedToPortal ? "请从学校门户选择教务系统，再打开个人课表或考试安排。"
                    : "可自行浏览学校门户和教务系统。手动打开课表或考试后会保存数据；点“读取”可连续获取两项。");
            return;
        }
        String kind = phase == 2 ? SchoolConfig.EXAMS : SchoolConfig.TIMETABLE;
        if (path.equals(Uri.parse(SchoolConfig.page(kind)).getPath())) {
            showStatus("正在等待" + SchoolConfig.label(kind) + "加载。");
        } else if (++automaticAttempts <= 3) {
            showStatus("正在读取" + SchoolConfig.label(kind) + "…");
            current.loadUrl(SchoolConfig.page(kind));
        } else showStatus("请从教务系统打开" + SchoolConfig.label(kind) + "，或点“读取”重试。");
    }

    private void receive(WebView sourceView, String text) {
        if (accepting || destroyed) return;
        final JSONObject capture;
        final String kind;
        try {
            capture = new JSONObject(text);
            kind = capture.optString("kind");
            if (!SchoolConfig.TIMETABLE.equals(kind) && !SchoolConfig.EXAMS.equals(kind)) return;
            if (sourceView != active() || sourceView.getUrl() == null) return;
            Uri source = Uri.parse(sourceView.getUrl());
            if (!"https".equals(source.getScheme()) || !"webvpn.ujs.edu.cn".equals(source.getHost()) || !Uri.parse(SchoolConfig.page(kind)).getPath().equals(source.getPath())) return;
            if (phase == 2 && !SchoolConfig.EXAMS.equals(kind)) return;
            if (phase == 1 && SchoolConfig.EXAMS.equals(kind)) return;
        } catch (Exception ignored) { return; }
        accepting = true;
        readButton.setEnabled(false);
        showStatus("已读取" + SchoolConfig.label(kind) + "，正在保存并检查完整性…");
        executor.execute(() -> {
            try {
                AppStore.Change change = SyncEngine.acceptCaptured(getApplicationContext(), capture);
                Notifier.clearLoginRequired(getApplicationContext());
                if (!change.initial && change.changed) Notifier.changed(getApplicationContext(), kind, change);
                runOnUiThread(() -> {
                    if (destroyed || isFinishing()) return;
                    accepting = false;
                    readButton.setEnabled(true);
                    returnedToPortal = false;
                    if (phase == 0) {
                        SyncScheduler.schedule(getApplicationContext());
                        setResult(RESULT_OK);
                        showStatus(SchoolConfig.label(kind) + "已保存，可继续浏览其他页面或点“返回”查看。");
                        return;
                    }
                    if (SchoolConfig.TIMETABLE.equals(kind)) {
                        phase = 2;
                        showStatus("课表已保存，正在读取考试安排…");
                        active().loadUrl(SchoolConfig.page(SchoolConfig.EXAMS));
                    } else {
                        SyncScheduler.schedule(getApplicationContext());
                        setResult(RESULT_OK);
                        startActivity(new Intent(LoginActivity.this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                        finish();
                    }
                });
            } catch (Exception error) {
                String message = error instanceof java.io.IOException ? error.getMessage() : "保存学校数据失败，原有数据已保留。";
                new AppStore(getApplicationContext()).setError(kind, message);
                runOnUiThread(() -> {
                    if (destroyed || isFinishing()) return;
                    accepting = false;
                    readButton.setEnabled(true);
                    showStatus(message + " 可在学校页面完成验证后点击“读取”。");
                });
            }
        });
    }

    private void showSavedLogin() {
        AppStore store = new AppStore(this);
        JSONObject saved;
        try { saved = store.savedLogin(); }
        catch (IllegalStateException error) { showStatus("无法读取已保存的账号密码，请先在应用设置中清除本机数据后重试。"); return; }
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(24), dp(8), dp(24), 0);
        EditText username = new EditText(this);
        username.setHint("一卡通号 / 账号");
        username.setSingleLine(true);
        username.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        username.setSaveEnabled(false);
        EditText password = new EditText(this);
        password.setHint("学校密码");
        password.setSingleLine(true);
        password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setSaveEnabled(false);
        fields.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        if (saved != null) {
            username.setText(saved.optString("username"));
            password.setText(saved.optString("password"));
        }
        fields.addView(username);
        fields.addView(password);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("记住账号密码")
                .setMessage("保存后仅加密存放在本机，下次打开学校统一认证页时填入。验证码及登录按钮仍需你操作。")
                .setView(fields).setNegativeButton("取消", null)
                .setNeutralButton("清除记忆", null)
                .setPositiveButton("保存并填入", null).create();
        dialog.setOnShowListener(ignored -> {
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                try {
                    store.saveLogin(username.getText().toString(), password.getText().toString());
                    dialog.dismiss();
                    showStatus("账号密码已加密保存在本机；进入学校统一认证页时会填入。");
                    fillSavedLogin(active(), true);
                } catch (IllegalArgumentException error) { password.setError(error.getMessage()); }
                catch (IllegalStateException error) { password.setError("账号密码加密保存失败，请重试。"); }
            });
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> {
                try {
                    store.clearSavedLogin();
                    fillRequest++;
                    dialog.dismiss();
                    showStatus("已清除本机记住的账号密码。");
                } catch (IllegalStateException error) { password.setError("清除账号密码失败，请重试。"); }
            });
        });
        dialog.setOnDismissListener(ignored -> { username.setText(""); password.setText(""); });
        dialog.show();
    }

    private void fillSavedLogin(WebView view, boolean overwrite) {
        if (view == null || destroyed) return;
        if (!LoginAutofill.supports(view.getUrl())) {
            if (overwrite) showStatus("账号密码已保存，当前页面无法填入。请在学校统一身份认证的“账号登录”页使用。");
            return;
        }
        attemptFill(view, view.getUrl(), documentGeneration, ++fillRequest, overwrite, 0);
    }

    private void attemptFill(WebView view, String url, long generation, long request, boolean overwrite, int attempt) {
        if (!isCurrentDocument(view, url, generation) || request != fillRequest) return;
        try {
            JSONObject saved = new AppStore(this).savedLogin();
            if (saved == null) return;
            view.evaluateJavascript(LoginAutofill.script(this, saved.optString("username"), saved.optString("password"), overwrite), result -> {
                if (!isCurrentDocument(view, url, generation) || request != fillRequest) return;
                if ("\"filled\"".equals(result)) showStatus("已填入记住的账号密码，请完成学校验证并点击网页中的登录按钮。");
                else if ("\"occupied\"".equals(result)) showStatus("已保留网页中现有的输入。");
                else if (attempt < 2) view.postDelayed(() -> attemptFill(view, url, generation, request, false, attempt + 1), 350L * (attempt + 1));
                else showStatus("当前未找到可填写的账号密码框。请切到“账号登录”，再点“账号 → 保存并填入”。");
            });
        } catch (Exception error) { showStatus("无法填入已保存的账号密码，请手动输入，或点“账号”重新保存。"); }
    }

    private boolean allowNavigation(Uri uri) {
        String host = uri.getHost();
        boolean allowed = "https".equalsIgnoreCase(uri.getScheme()) && host != null && (host.equalsIgnoreCase("ujs.edu.cn") || host.toLowerCase(java.util.Locale.ROOT).endsWith(".ujs.edu.cn"));
        if (!allowed) showStatus("当前只在学校 HTTPS 页面内完成登录和读取。");
        return allowed;
    }
    private boolean isLogin(String path) {
        String lower = path.toLowerCase(java.util.Locale.ROOT);
        return lower.endsWith("/login") || lower.contains("/cas/") || lower.contains("/authserver/");
    }
    private void closeWindow(WebView view) {
        if (!windows.remove(view)) return;
        browserArea.removeView(view);
        view.destroy();
        if (active() != null) {
            active().setVisibility(View.VISIBLE);
            if (active().getAlpha() == 0f && AcademicLoginRecovery.isAcademicLoginUrl(active().getUrl()))
                blockAcademicLogin(active(), true);
        } else if (!destroyed) finish();
    }
    private WebView active() { return windows.isEmpty() ? null : windows.get(windows.size() - 1); }
    private void showStatus(String message) { if (!destroyed) status.setText(message); }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    @Override public void onBackPressed() {
        WebView current = active();
        if (current != null && current.canGoBack()) current.goBack();
        else if (windows.size() > 1) closeWindow(current);
        else super.onBackPressed();
    }
    @Override protected void onDestroy() {
        destroyed = true;
        for (WebView view : windows) { browserArea.removeView(view); view.stopLoading(); view.destroy(); }
        windows.clear();
        executor.shutdown();
        super.onDestroy();
    }
}
