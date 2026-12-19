package com.tron.chat;

import android.content.*;
import android.security.keystore.*;
import android.util.Base64;
import java.security.KeyStore;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.json.*;

final class Store {
    private static final PasswordCache passwords = new PasswordCache();
    static final class CredentialException extends java.io.IOException {
        CredentialException(Exception cause) {
            super("Saved password unavailable. Open connection settings and enter the server password again.\n\n"
                    + ConnectionErrors.diagnostic("Reading saved password", cause), cause);
        }
    }

    static android.content.SharedPreferences prefs(Context c) { return c.getSharedPreferences("tron", 0); }
    static String url(Context c) { return prefs(c).getString("url", ""); }
    static synchronized javax.crypto.SecretKey key(boolean create) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
        if (!ks.containsAlias("tron_password")) {
            if (!create) throw new java.security.KeyStoreException("Saved password key is missing");
            KeyGenerator gen = KeyGenerator.getInstance("AES", "AndroidKeyStore");
            gen.init(new KeyGenParameterSpec.Builder("tron_password", KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            gen.generateKey();
        }
        return (javax.crypto.SecretKey)ks.getKey("tron_password", null);
    }
    static synchronized String password(Context c) throws CredentialException {
        String saved = prefs(c).getString("password", "");
        try { return passwords.read(saved, () -> decrypt(saved)); }
        catch (Exception error) { throw new CredentialException(error); }
    }
    private static String decrypt(String saved) throws Exception {
        String[] parts = saved.split(":", -1);
        if (parts.length != 2 || parts[0].isEmpty() || parts[1].isEmpty())
            throw new java.security.GeneralSecurityException("Invalid saved password record");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), java.nio.charset.StandardCharsets.UTF_8);
    }
    static synchronized void credentials(Context c, String url, String password) throws Exception {
        // Reconnecting must work even when the old encrypted record cannot be read.
        String previous = null;
        try { previous = password(c); } catch (CredentialException unreadable) { }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key(true));
        String encrypted = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":" +
            Base64.encodeToString(cipher.doFinal(password.getBytes(java.nio.charset.StandardCharsets.UTF_8)), Base64.NO_WRAP);
        // Check the saved representation before publishing it or caching the input.
        if (!password.equals(decrypt(encrypted))) throw new java.io.IOException("Could not verify saved password");
        android.content.SharedPreferences.Editor editor = prefs(c).edit();
        if (!url.equals(url(c)) || (previous != null && !password.equals(previous)))
            editor.remove("history").remove("cursor").remove("notified");
        if (!editor.putString("url", url).putString("password", encrypted).commit())
            throw new java.io.IOException("Could not save connection settings");
        passwords.remember(encrypted, password);
    }
    static synchronized void forgetPassword() { passwords.clear(); }
    static synchronized JSONArray history(Context c) {
        try { return new JSONArray(prefs(c).getString("history", "[]")); } catch (Exception e) { return new JSONArray(); }
    }
    static synchronized void append(Context c, JSONArray messages) throws Exception {
        JSONArray saved = history(c); long last = prefs(c).getLong("cursor", 0);
        for (int i=0; i<messages.length(); i++) {
            JSONObject m = messages.getJSONObject(i);
            if (m.getLong("id") > last) { saved.put(m); last = m.getLong("id"); }
        }
        JSONArray trimmed = new JSONArray();
        for (int i=Math.max(0, saved.length()-500); i<saved.length(); i++) trimmed.put(saved.get(i));
        prefs(c).edit().putString("history", trimmed.toString()).putLong("cursor", last).apply();
    }
    static void broadcast(Context c) { c.sendBroadcast(new Intent("com.tron.chat.UPDATE").setPackage(c.getPackageName())); }
}
