package cn.campusai.ujscompanion;

import android.content.Context;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/** The school's desktop and mobile password forms share this WebVPN CAS endpoint. */
public final class LoginAutofill {
    private static final String LOGIN_PATH = "/https/77726476706e69737468656265737421e0f6528f69256243300d8db9d6562d/cas/login";
    private LoginAutofill() {}

    public static boolean supports(String url) {
        if (url == null) return false;
        try {
            URI address = URI.create(url);
            if (!"https".equalsIgnoreCase(address.getScheme())
                    || !"webvpn.ujs.edu.cn".equalsIgnoreCase(address.getHost())
                    || address.getRawUserInfo() != null
                    || (address.getPort() != -1 && address.getPort() != 443)) return false;
            String path = address.getRawPath();
            return LOGIN_PATH.equals(path) || (path != null && path.startsWith(LOGIN_PATH + ";jsessionid=")
                    && path.substring(LOGIN_PATH.length()).matches(";jsessionid=[A-Za-z0-9._!~\\-]+"));
        } catch (IllegalArgumentException invalid) { return false; }
    }

    /** Caller checks supports() before evaluating; the script checks the current page again. */
    public static String script(Context context, String username, String password, boolean overwrite) throws IOException {
        if (username == null || username.trim().isEmpty() || username.length() > 256
                || password == null || password.isEmpty() || password.length() > 1024
                || username.indexOf('\r') >= 0 || username.indexOf('\n') >= 0
                || password.indexOf('\r') >= 0 || password.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("请填写有效的学校账号和密码");
        }
        try (InputStream input = context.getAssets().open("fill-login.js");
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            for (int count; (count = input.read(buffer)) != -1;) output.write(buffer, 0, count);
            String function = new String(output.toByteArray(), StandardCharsets.UTF_8).trim();
            return function + "(" + quote(username) + "," + quote(password) + "," + overwrite + ");";
        }
    }

    private static String quote(String value) {
        return JSONObject.quote(value).replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
    }
}
