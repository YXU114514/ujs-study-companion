package cn.campusai.ujscompanion;

import org.junit.Test;
import static org.junit.Assert.*;

public class AcademicLoginRecoveryTest {
    private static final String PAGE = SchoolConfig.PROXY + "/xtgl/login_slogin.html";
    private static final String DIRECT = "https://jwxt.ujs.edu.cn/xtgl/login_slogin.html";

    @Test public void recognizesOnlyTheObservedAcademicLoginAddress() {
        for (String url : new String[] {
                PAGE, PAGE + "?language=zh_CN#top", PAGE + ";jsessionid=synthetic.a_1-2?language=zh_CN",
                PAGE.replace("ujs.edu.cn/", "ujs.edu.cn:443/"),
                PAGE.replace("/http/", "/https/"), DIRECT, DIRECT + "?language=zh_CN"
        }) assertTrue(url, AcademicLoginRecovery.isAcademicLoginUrl(url));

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

    @Test public void refreshBudgetIsRearmedOnlyByAnExplicitReset() {
        AcademicLoginRecovery recovery = new AcademicLoginRecovery();
        assertTrue(recovery.takeReload());
        for (int i = 0; i < 4; i++) assertFalse(recovery.takeReload());
        recovery.reset();
        assertTrue(recovery.takeReload());
        assertFalse(recovery.takeReload());
    }
}
