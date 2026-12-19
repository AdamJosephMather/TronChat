package com.tron.chat;

/** Process-only cache, keyed by the exact encrypted preferences value. */
final class PasswordCache {
    interface Unlock { String run() throws Exception; }
    private String saved, plain;

    synchronized String read(String value, Unlock unlock) throws Exception {
        if (value.isEmpty()) { clear(); return ""; }
        if (value.equals(saved)) return plain;
        // A failed unlock must never fall back to another account's password.
        clear();
        String result = unlock.run();
        remember(value, result);
        return result;
    }
    synchronized void remember(String value, String password) {
        saved = value; plain = password;
    }
    synchronized void clear() { saved = null; plain = null; }
}
