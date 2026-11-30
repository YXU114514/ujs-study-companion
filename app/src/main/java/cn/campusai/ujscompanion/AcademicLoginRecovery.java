package cn.campusai.ujscompanion;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Identifies the school teaching system's local login page and limits its automatic refresh. */
final class AcademicLoginRecovery {
    private static final String LOGIN_PATH = "/xtgl/login_slogin.html";
    private static final List<String> LOGIN_URLS = Arrays.asList(
            SchoolConfig.PROXY + LOGIN_PATH,
            SchoolConfig.PROXY.replace("/http/", "/https/") + LOGIN_PATH,
            "https://jwxt.ujs.edu.cn" + LOGIN_PATH);
    private static final Pattern SESSION_SUFFIX = Pattern.compile(";jsessionid=[A-Za-z0-9._!~-]+$");
    private boolean reloaded;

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

    /** Returns a boolean only. The school's password input changes from text to password on focus. */
    static String probeScript() {
        return """
                (() => {
                  const url = new URL(location.href);
                  const path = url.pathname.replace(/;jsessionid=[A-Za-z0-9._!~-]+$/, '');
                  const allowed = ['%s'];
                  if (window !== window.top || url.username || url.password
                      || !allowed.includes(url.origin + path) || document.title.trim() !== '教学管理信息服务平台') return false;
                  const account = document.querySelector('input#yhm[name="yhm"]');
                  const form = account && account.form;
                  if (!form || form.method !== 'post' || account.type !== 'text') return false;
                  const password = form.querySelector('input#mm[name="mm"]');
                  if (!password || !['text', 'password'].includes(password.type) || !form.querySelector('button#dl')) return false;
                  return !Array.from(form.elements).some(field =>
                    ['text', 'password', 'tel', 'number'].includes(field.type) && field.value.length > 0);
                })()
                """.replace("%s", String.join("','", LOGIN_URLS));
    }

    boolean takeReload() {
        if (reloaded) return false;
        reloaded = true;
        return true;
    }

    void reset() { reloaded = false; }
}
