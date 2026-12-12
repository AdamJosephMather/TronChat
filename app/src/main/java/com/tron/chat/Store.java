package com.tron.chat;

import android.content.*;
import android.security.keystore.*;
import android.util.Base64;
import java.security.KeyStore;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.json.*;

final class Store {
    static android.content.SharedPreferences prefs(Context c) { return c.getSharedPreferences("tron", 0); }
    static String url(Context c) { return prefs(c).getString("url", ""); }
    static javax.crypto.SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
        if (!ks.containsAlias("tron_password")) {
            KeyGenerator gen = KeyGenerator.getInstance("AES", "AndroidKeyStore");
            gen.init(new KeyGenParameterSpec.Builder("tron_password", KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            gen.generateKey();
        }
        return (javax.crypto.SecretKey)ks.getKey("tron_password", null);
    }
    static String password(Context c) throws Exception {
        String saved = prefs(c).getString("password", "");
        if (saved.isEmpty()) return "";
        String[] parts = saved.split(":"); Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), java.nio.charset.StandardCharsets.UTF_8);
    }
    static void credentials(Context c, String url, String password) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key());
        String encrypted = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":" +
            Base64.encodeToString(cipher.doFinal(password.getBytes(java.nio.charset.StandardCharsets.UTF_8)), Base64.NO_WRAP);
        android.content.SharedPreferences.Editor editor = prefs(c).edit();
        if (!url.equals(url(c)) || !password.equals(password(c))) editor.remove("history").remove("cursor").remove("notified");
        editor.putString("url", url).putString("password", encrypted).apply();
    }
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
