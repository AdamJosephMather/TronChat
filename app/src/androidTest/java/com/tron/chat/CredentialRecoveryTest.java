package com.tron.chat;

import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class CredentialRecoveryTest {
    @Test public void missingKeyRequiresReentryAndReconnectCreatesReplacement() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        try {
            Store.prefs(context).edit().clear().commit();
            Store.credentials(context, "https://example.test", "password");
            java.security.KeyStore keys = java.security.KeyStore.getInstance("AndroidKeyStore");
            keys.load(null);
            keys.deleteEntry("tron_password");
            Store.forgetPassword();
            try { Store.password(context); fail("Missing key should fail"); }
            catch (Store.CredentialException expected) { }
            assertFalse("Reading must not silently replace a missing key", keys.containsAlias("tron_password"));
            Store.credentials(context, "https://example.test", "replacement");
            Store.forgetPassword();
            assertEquals("replacement", Store.password(context));
        } finally {
            Store.prefs(context).edit().clear().commit();
            Store.forgetPassword();
        }
    }

    @Test public void reconnectReplacesUnreadablePasswordAndKeepsSameServerHistory() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        try {
            Store.prefs(context).edit().clear().commit();
            Store.credentials(context, "https://example.test", "original-password");
            Store.prefs(context).edit().putString("password", "damaged")
                    .putLong("cursor", 7).commit();
            Store.forgetPassword();
            try { Store.password(context); fail("Damaged password should fail"); }
            catch (Store.CredentialException expected) { }
            Store.credentials(context, "https://example.test", "reentered-password");
            Store.forgetPassword(); // Force a real Keystore read after saving.
            assertEquals("reentered-password", Store.password(context));
            assertEquals(7, Store.prefs(context).getLong("cursor", 0));
        } finally {
            Store.prefs(context).edit().clear().commit();
            Store.forgetPassword();
        }
    }
}
