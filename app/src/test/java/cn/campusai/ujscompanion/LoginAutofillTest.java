package cn.campusai.ujscompanion;

import org.junit.Test;
import static org.junit.Assert.*;

public class LoginAutofillTest {
    private static final String PAGE = "https://webvpn.ujs.edu.cn/https/77726476706e69737468656265737421e0f6528f69256243300d8db9d6562d/cas/login";

    @Test public void onlyObservedCasPasswordPageCanReceiveCredentials() {
        assertTrue(LoginAutofill.supports(PAGE));
        assertTrue(LoginAutofill.supports(PAGE + "?service=https%3A%2F%2Fwebvpn.ujs.edu.cn%2Flogin"));
        assertTrue(LoginAutofill.supports(PAGE + ";jsessionid=synthetic-Abc_123!4?service=test"));
        assertTrue(LoginAutofill.supports(PAGE.replace("ujs.edu.cn/", "ujs.edu.cn:443/")));
    }

    @Test public void unrelatedOrAmbiguousAddressesNeverReceiveCredentials() {
        for (String url : new String[]{null, "", "invalid address", SchoolConfig.LOGIN_URL,
                SchoolConfig.page(SchoolConfig.TIMETABLE), PAGE.replace("https:", "http:"),
                "https://pass.ujs.edu.cn/cas/login?service=synthetic", SchoolConfig.ORIGIN + "/cas/login",
                PAGE.replace("webvpn.ujs.edu.cn", "webvpn.ujs.edu.cn.example.com"),
                PAGE.replace("webvpn.ujs.edu.cn", "sso.ujs.edu.cn"),
                PAGE.replace("https://", "https://user@"),
                PAGE.replace("ujs.edu.cn/", "ujs.edu.cn:8443/"),
                PAGE + "/", PAGE + ".html", PAGE + ";jsessionid=", PAGE + ";jsessionid=abc/other",
                PAGE + ";other=abc", PAGE + "%3Bjsessionid=abc", PAGE.replace("/cas/login", "/cas/../cas/login")}) {
            assertFalse("Unexpected allowed address: " + url, LoginAutofill.supports(url));
        }
    }

    @Test public void invalidCredentialsAreRejectedBeforeLoadingInjectionScript() throws Exception {
        for (String[] pair : new String[][]{{"", "secret"}, {"  ", "secret"}, {"user", ""},
                {"u".repeat(257), "secret"}, {"user", "p".repeat(1025)},
                {"user\nname", "secret"}, {"user", "secret\r"}, {null, "secret"}, {"user", null}}) {
            try {
                LoginAutofill.script(null, pair[0], pair[1], false);
                fail("Invalid credentials accepted");
            } catch (IllegalArgumentException expected) { }
        }
    }
}
