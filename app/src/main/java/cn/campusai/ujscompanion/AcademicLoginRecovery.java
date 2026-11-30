package cn.campusai.ujscompanion;

import android.net.Uri;
import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Identifies the school teaching system's local login page. */
final class AcademicLoginRecovery {
    private static final String LOGIN_PATH = "/xtgl/login_slogin.html";
    private static final List<String> LOGIN_URLS = Arrays.asList(
            SchoolConfig.PROXY + LOGIN_PATH,
            SchoolConfig.PROXY.replace("/http/", "/https/") + LOGIN_PATH,
            "https://jwxt.ujs.edu.cn" + LOGIN_PATH);
    private static final Pattern SESSION_SUFFIX = Pattern.compile(";jsessionid=[A-Za-z0-9._!~-]+$");
    private AcademicLoginRecovery() {}

    // The undergraduate teaching site publishes these two HTTP entry links.
    // Open the corresponding HTTPS WebVPN route even when the direct HTTPS site redirects to HTTP.
    static String vpnEntryFor(Uri link) {
        if (!"http".equalsIgnoreCase(link.getScheme()) || !"jwxt.ujs.edu.cn".equalsIgnoreCase(link.getHost())
                || link.getEncodedUserInfo() != null || (link.getPort() != -1 && link.getPort() != 80)
                || link.getEncodedQuery() != null) return null;
        String path = link.getEncodedPath();
        if (path == null || path.isEmpty() || "/".equals(path)) return SchoolConfig.PROXY + "/";
        return "/sso/jziotlogin".equals(path) ? SchoolConfig.PROXY + path : null;
    }

    static boolean isAcademicLoginUrl(String url) {
        if (url == null) return false;
        try {
            URI page = URI.create(url);
            if (!"https".equalsIgnoreCase(page.getScheme()) || page.getHost() == null
                    || page.getRawUserInfo() != null || (page.getPort() != -1 && page.getPort() != 443)) return false;
            String path = SESSION_SUFFIX.matcher(page.getRawPath()).replaceFirst("");
            return LOGIN_URLS.contains("https://" + page.getHost().toLowerCase(Locale.ROOT) + path);
        } catch (IllegalArgumentException invalidUrl) {
            return false;
        }
    }
}
