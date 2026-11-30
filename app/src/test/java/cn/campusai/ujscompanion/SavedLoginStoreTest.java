package cn.campusai.ujscompanion;

import android.security.keystore.KeyGenParameterSpec;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.Key;
import java.security.KeyStore;
import java.security.KeyStoreSpi;
import java.security.Provider;
import java.security.SecureRandom;
import java.security.Security;
import java.security.cert.Certificate;
import java.security.spec.AlgorithmParameterSpec;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;

import javax.crypto.KeyGenerator;
import javax.crypto.KeyGeneratorSpi;
import javax.crypto.SecretKey;

import static org.junit.Assert.*;

/** Synthetic credentials only. The test provider stores keys in memory; AES/GCM is real. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SavedLoginStoreTest {
    private static final String ACCOUNT = "fixture-account";
    private static final String PASSWORD = "  fixture-secret-'\"\\中文  ";
    private static final Map<String, SecretKey> KEYS = new HashMap<>();
    private AppStore store;
    private File session;
    private File cache;
    private Provider provider;

    @Before public void setup() throws Exception {
        assertNull("Do not replace an installed AndroidKeyStore provider", Security.getProvider("AndroidKeyStore"));
        provider = new Provider("AndroidKeyStore", 1.0, "In-memory keys for tests") {};
        provider.put("KeyStore.AndroidKeyStore", MemoryKeyStore.class.getName());
        provider.put("KeyGenerator.AES", MemoryKeyGenerator.class.getName());
        Security.addProvider(provider);
        KEYS.clear();
        File files = RuntimeEnvironment.getApplication().getFilesDir();
        session = new File(files, "companion-session-v1.bin");
        cache = new File(files, "companion-cache-v1.json");
        for (File file : new File[]{session, cache}) {
            for (String suffix : new String[]{"", ".bak", ".new"}) {
                Files.deleteIfExists(new File(file.getPath() + suffix).toPath());
            }
        }
        store = new AppStore(RuntimeEnvironment.getApplication());
    }

    @After public void cleanup() {
        if (provider != null && Security.getProvider("AndroidKeyStore") == provider) {
            Security.removeProvider("AndroidKeyStore");
        }
        KEYS.clear();
    }

    @Test public void credentialsSurviveReopeningWithoutPlaintextOnDisk() throws Exception {
        assertNull(store.savedLogin());
        store.saveLogin("  " + ACCOUNT + "  ", PASSWORD);
        JSONObject reopened = new AppStore(RuntimeEnvironment.getApplication()).savedLogin();
        assertEquals(ACCOUNT, reopened.getString("username"));
        assertEquals(PASSWORD, reopened.getString("password"));
        String disk = new String(Files.readAllBytes(session.toPath()), StandardCharsets.UTF_8);
        assertFalse(disk.contains(ACCOUNT));
        assertFalse(disk.contains("fixture-secret"));
        assertFalse(disk.contains("savedLogin"));
        assertFalse(cache.exists());
        JSONObject envelope = new JSONObject(disk);
        assertEquals(1, envelope.getInt("version"));
        assertTrue(envelope.has("iv"));
        assertTrue(envelope.has("ciphertext"));
        reopened.put("password", "changed-only-in-return-value");
        assertEquals(PASSWORD, store.savedLogin().getString("password"));
    }

    @Test public void clearingRememberedAccountPreservesSessionsAndTemplates() throws Exception {
        JSONObject template = new JSONObject().put("url", "fixture-query");
        store.saveTemplate(SchoolConfig.TIMETABLE, template);
        store.snapshotCookies(SchoolConfig.ORIGIN, "fixture_session=value");
        store.saveLogin(ACCOUNT, PASSWORD);
        store.saveTemplate(SchoolConfig.EXAMS, template);
        store.snapshotCookies(SchoolConfig.ORIGIN, "fixture_session=updated");
        assertEquals(PASSWORD, store.savedLogin().getString("password"));
        store.clearSavedLogin();
        assertNull(new AppStore(RuntimeEnvironment.getApplication()).savedLogin());
        assertEquals("fixture_session=updated", store.cookieFor(SchoolConfig.ORIGIN));
        assertEquals("fixture-query", store.template(SchoolConfig.TIMETABLE).getString("url"));
        assertEquals("fixture-query", store.template(SchoolConfig.EXAMS).getString("url"));
    }

    @Test public void invalidCredentialsDoNotReplacePreviousAccount() throws Exception {
        store.saveLogin(ACCOUNT, PASSWORD);
        for (String[] invalid : new String[][]{{null, PASSWORD}, {"   ", PASSWORD},
                {"a".repeat(257), PASSWORD}, {ACCOUNT, null}, {ACCOUNT, ""},
                {ACCOUNT, "p".repeat(1025)}, {"fixture\naccount", PASSWORD},
                {ACCOUNT, "fixture\rpassword"}}) {
            try { store.saveLogin(invalid[0], invalid[1]); fail("invalid credentials accepted"); }
            catch (IllegalArgumentException expected) { }
            assertEquals(PASSWORD, store.savedLogin().getString("password"));
        }
    }

    @Test public void damagedEncryptedStoreFailsWithoutDiscardingExistingFile() throws Exception {
        store.saveLogin(ACCOUNT, PASSWORD);
        JSONObject envelope = new JSONObject(new String(Files.readAllBytes(session.toPath()), StandardCharsets.UTF_8));
        String cipher = envelope.getString("ciphertext");
        envelope.put("ciphertext", (cipher.startsWith("A") ? "B" : "A") + cipher.substring(1));
        byte[] damaged = envelope.toString().getBytes(StandardCharsets.UTF_8);
        Files.write(session.toPath(), damaged);
        try { store.savedLogin(); fail("tampered store accepted"); }
        catch (IllegalStateException expected) { }
        try { store.saveLogin("replacement", "replacement-password"); fail("damaged store overwritten"); }
        catch (IllegalStateException expected) { }
        try { store.clearSavedLogin(); fail("damaged store silently cleared"); }
        catch (IllegalStateException expected) { }
        assertArrayEquals(damaged, Files.readAllBytes(session.toPath()));
    }

    @Test public void resetRemovesRememberedAccountAndEncryptionKey() {
        store.saveLogin(ACCOUNT, PASSWORD);
        assertFalse(KEYS.isEmpty());
        store.reset();
        assertNull(store.savedLogin());
        assertFalse(session.exists());
        assertTrue(KEYS.isEmpty());
    }

    public static final class MemoryKeyGenerator extends KeyGeneratorSpi {
        private String alias;
        @Override protected void engineInit(SecureRandom random) { throw new UnsupportedOperationException(); }
        @Override protected void engineInit(int size, SecureRandom random) { throw new UnsupportedOperationException(); }
        @Override protected void engineInit(AlgorithmParameterSpec parameters, SecureRandom random) {
            alias = ((KeyGenParameterSpec) parameters).getKeystoreAlias();
        }
        @Override protected SecretKey engineGenerateKey() {
            try {
                KeyGenerator generator = KeyGenerator.getInstance("AES", "SunJCE");
                generator.init(256);
                SecretKey key = generator.generateKey();
                KEYS.put(alias, key);
                return key;
            } catch (Exception error) { throw new IllegalStateException(error); }
        }
    }

    public static final class MemoryKeyStore extends KeyStoreSpi {
        @Override public KeyStore.Entry engineGetEntry(String alias, KeyStore.ProtectionParameter protection) {
            SecretKey key = KEYS.get(alias);
            return key == null ? null : new KeyStore.SecretKeyEntry(key);
        }
        @Override public Key engineGetKey(String alias, char[] password) { return KEYS.get(alias); }
        @Override public void engineDeleteEntry(String alias) { KEYS.remove(alias); }
        @Override public boolean engineContainsAlias(String alias) { return KEYS.containsKey(alias); }
        @Override public boolean engineIsKeyEntry(String alias) { return KEYS.containsKey(alias); }
        @Override public int engineSize() { return KEYS.size(); }
        @Override public Enumeration<String> engineAliases() { return Collections.enumeration(KEYS.keySet()); }
        @Override public void engineLoad(InputStream stream, char[] password) { }
        @Override public void engineStore(OutputStream stream, char[] password) { throw new UnsupportedOperationException(); }
        @Override public Certificate[] engineGetCertificateChain(String alias) { return null; }
        @Override public Certificate engineGetCertificate(String alias) { return null; }
        @Override public Date engineGetCreationDate(String alias) { return null; }
        @Override public boolean engineIsCertificateEntry(String alias) { return false; }
        @Override public String engineGetCertificateAlias(Certificate certificate) { return null; }
        @Override public void engineSetCertificateEntry(String alias, Certificate certificate) { throw new UnsupportedOperationException(); }
        @Override public void engineSetKeyEntry(String alias, Key key, char[] password, Certificate[] chain) { throw new UnsupportedOperationException(); }
        @Override public void engineSetKeyEntry(String alias, byte[] key, Certificate[] chain) { throw new UnsupportedOperationException(); }
    }
}
