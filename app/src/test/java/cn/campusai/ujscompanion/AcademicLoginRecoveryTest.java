package cn.campusai.ujscompanion;

import org.junit.Test;
import static org.junit.Assert.*;

public class AcademicLoginRecoveryTest {
    private static final String PAGE = SchoolConfig.PROXY + "/xtgl/login_slogin.html";
    private static final String DIRECT = "https://jwxt.ujs.edu.cn/xtgl/login_slogin.html";

    @Test public void recognizesTheDirectLoginAndBothWebVpnRoutes() {
        for (String page : new String[] { PAGE, PAGE.replace("/http/", "/https/"), DIRECT }) {
            for (String url : new String[] {
                    page, page + "?language=zh_CN#top",
                    page + ";jsessionid=synthetic.a_1-2?language=zh_CN",
                    page.replace("ujs.edu.cn/", "ujs.edu.cn:443/")
            }) assertTrue(url, AcademicLoginRecovery.isAcademicLoginUrl(url));
        }
    }

    @Test public void leavesSchoolAuthenticationQueriesAndLookalikeAddressesAlone() {
        for (String url : new String[] {
                null, "", "not a url", SchoolConfig.LOGIN_URL, SchoolConfig.PROXY,
                SchoolConfig.page(SchoolConfig.EXAMS), SchoolConfig.page(SchoolConfig.TIMETABLE),
                SchoolConfig.ORIGIN + "/cas/login", SchoolConfig.ORIGIN + "/xtgl/login_slogin.html",
                DIRECT.replace("https:", "http:"), DIRECT.replace("jwxt", "jjxk"),
                DIRECT.replace("jwxt", "webvpn"), PAGE.replace("https:", "http:"),
                PAGE.replace("webvpn.ujs.edu.cn", "webvpn.ujs.edu.cn.example.org"),
                PAGE.replace("https://", "https://user@"), PAGE.replace("ujs.edu.cn/", "ujs.edu.cn:8443/"),
                PAGE.replace("/xtgl/", "/xtgl/../xtgl/"), PAGE.replace("/xtgl/", "/%78tgl/"),
                PAGE + "/", PAGE + ".bak", PAGE + ";jsessionid=", PAGE + ";jsessionid=abc/extra",
                PAGE + "%3Bjsessionid=abc", SchoolConfig.ORIGIN + "/?next=" + PAGE
        }) assertFalse(url, AcademicLoginRecovery.isAcademicLoginUrl(url));
    }

}
