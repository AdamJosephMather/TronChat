package com.tron.chat;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.security.GeneralSecurityException;

public class PasswordCacheTest {
    @Test public void concurrentRequestsUnlockOnce() throws Exception {
        PasswordCache cache = new PasswordCache();
        AtomicInteger unlocks = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<String>> results = new ArrayList<>();
            for (int i=0; i<32; i++) results.add(pool.submit(() -> cache.read("encrypted", () -> {
                unlocks.incrementAndGet(); Thread.sleep(10); return "password";
            })));
            for (Future<String> result : results) assertEquals("password", result.get(3, TimeUnit.SECONDS));
            assertEquals(1, unlocks.get());
        } finally { pool.shutdownNow(); }
    }
    @Test public void changedRecordCannotReusePreviousPasswordAndCanRecover() throws Exception {
        PasswordCache cache = new PasswordCache();
        assertEquals("first",cache.read("old", () -> "first"));
        try {
            cache.read("damaged", () -> { throw new GeneralSecurityException(); });
            fail("Unreadable record must fail");
        } catch (GeneralSecurityException expected) { }
        cache.remember("replacement", "second");
        assertEquals("second", cache.read("replacement", () -> { throw new AssertionError("Unexpected unlock"); }));
    }
    @Test public void failedUnlockCanSucceedOnNextAttempt() throws Exception {
        PasswordCache cache = new PasswordCache();
        try {
            cache.read("encrypted", () -> { throw new GeneralSecurityException(); });
            fail("Unlock should fail");
        } catch (GeneralSecurityException expected) { }
        assertEquals("recovered", cache.read("encrypted", () -> "recovered"));
    }
    @Test public void clearingCredentialsDiscardsCachedPassword() throws Exception {
        PasswordCache cache = new PasswordCache();
        cache.remember("encrypted", "password");
        assertEquals("", cache.read("", () -> { throw new AssertionError(); }));
        AtomicInteger calls = new AtomicInteger();
        cache.read("encrypted", () -> { calls.incrementAndGet(); return "password"; });
        cache.clear();
        cache.read("encrypted", () -> { calls.incrementAndGet(); return "password"; });
        assertEquals(2, calls.get());
    }
}
