package com.tron.chat;

import java.io.*;
import java.net.*;
import org.json.*;
import android.content.Context;

final class Api {
    static byte[] request(String base, String password, String path, JSONObject body) throws Exception {
        HttpURLConnection conn = (HttpURLConnection)new URL(base + path).openConnection();
        conn.setConnectTimeout(12000); conn.setReadTimeout(32000); conn.setInstanceFollowRedirects(false);
        conn.setRequestProperty("Authorization", "Bearer " + password);
        try {
            if (body != null) {
                conn.setRequestMethod("POST"); conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                byte[] data = body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(data.length);
                try (OutputStream out = conn.getOutputStream()) { out.write(data); }
            }
            int code = conn.getResponseCode();
            if (code != 200) {
                if (code == 401) throw new IOException("Incorrect password. Open connection settings.");
                if (code == 429) throw new IOException("Too many login attempts. Wait one minute.");
                throw new IOException("Server returned HTTP " + code);
            }
            try (InputStream in = conn.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192]; int count;
                while ((count = in.read(buffer)) != -1) {
                    out.write(buffer, 0, count);
                    if (out.size() > 14*1024*1024) throw new IOException("Response too large");
                }
                return out.toByteArray();
            }
        } catch (javax.net.ssl.SSLException error) {
            throw ConnectionErrors.explain(error);
        } finally { conn.disconnect(); }
    }
    static JSONObject json(Context c, String path, JSONObject body) throws Exception {
        return new JSONObject(new String(request(Store.url(c), Store.password(c), path, body), java.nio.charset.StandardCharsets.UTF_8));
    }
}
