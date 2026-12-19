package com.watlis.app;

import androidx.room.Room;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.watlis.app.data.*;
import org.junit.*;
import org.junit.runner.RunWith;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class LanSyncInstrumentedTest {
    private WatlisDatabase a, b;
    private WatlisRepository ar, br;
    private SyncEngine ae, be;
    @Before public void setup() {
        android.content.Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        a = Room.inMemoryDatabaseBuilder(context, WatlisDatabase.class).build(); b = Room.inMemoryDatabaseBuilder(context, WatlisDatabase.class).build();
        ar = new WatlisRepository(a); br = new WatlisRepository(b); ar.refresh(); br.refresh();
        ae = new SyncEngine(a, ar, "lan-phone"); be = new SyncEngine(b, br, "lan-tablet");
        MediaEntity title = new MediaEntity(); title.title = "LAN fixture";
        UserProgressEntity progress = new UserProgressEntity(); progress.currentProgress = 24.5;
        ar.saveMedia(title, progress, Collections.emptyList()); ar.incrementProgress(title.id, 1);
    }
    @After public void close() { a.close(); b.close(); }
    @Test public void encryptedDuplexMergeRepeatAndUndoDoNotDuplicate() throws Exception {
        exchange(true); assertEquals(ae.capture().fingerprint(), be.capture().fingerprint());
        exchange(true); assertEquals(1, br.media().size());
        long id = br.media().get(0).id; assertEquals(25.5, br.progress(id).currentProgress, 0);
        assertEquals(1, b.progressHistoryDao().forBackup(id).size());
        assertTrue(br.undoProgress(id, b.progressHistoryDao().latest(id).token)); exchange(true);
        assertEquals(24.5, ar.progress(ar.media().get(0).id).currentProgress, 0);
    }
    @Test public void decliningPeerVerificationDoesNotShareOrApplyCollection() throws Exception {
        exchange(false); assertTrue(br.media().isEmpty()); assertEquals(1, ar.media().size());
        // capture() writes sync identity metadata; absence proves even capture was gated by verification.
        assertTrue(a.syncStateDao().all().isEmpty()); assertTrue(b.syncStateDao().all().isEmpty());
    }
    @Test public void internetHostsMalformedPortsAndDnsNamesAreRejected() throws Exception {
        for (String value : new String[]{"example.com:80", "8.8.8.8:443", "192.168.1.1:0", "192.168.1.1:65536", "192.168.300.1:10", "http://192.168.1.1:10", "192.168.1.1"}) {
            try { LanSyncSession.endpoint(value); fail(value); } catch (java.io.IOException expected) { }
        }
        assertEquals(45321, LanSyncSession.endpoint("192.168.43.1:45321").getPort());
    }
    @Test public void freshNoncesAndDifferentKeysChangeVerificationCode() throws Exception {
        byte[] host = {1}, guest = {2}, hn = {3}, gn = {4};
        String code = LanSyncSession.verificationCode(host, guest, hn, gn);
        assertEquals(39, code.length());
        assertNotEquals(code, LanSyncSession.verificationCode(host, new byte[]{5}, hn, gn));
        assertNotEquals(code, LanSyncSession.verificationCode(host, guest, new byte[]{9}, gn));
    }
    @Test public void cancellingAWaitingHostClosesThePortWithoutCapturingData() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor(); CompletableFuture<String> address = new CompletableFuture<>();
        LanSyncSession host = new LanSyncSession(ae, review(address, new CompletableFuture<>(), new CompletableFuture<>(), false));
        Future<?> waiting = pool.submit(() -> { try { host.run(true, "127.0.0.1"); fail("A cancelled listener must not finish a sync"); } catch (java.io.IOException expected) { } catch (Exception error) { throw new RuntimeException(error); } });
        try {
            java.net.InetSocketAddress endpoint = LanSyncSession.endpoint(address.get(10, TimeUnit.SECONDS));
            host.close(); waiting.get(5, TimeUnit.SECONDS);
            try (java.net.Socket probe = new java.net.Socket()) {
                try { probe.connect(endpoint, 1000); fail("Cancelled listener remained open"); } catch (java.io.IOException expected) { }
            }
            assertTrue(a.syncStateDao().all().isEmpty());
        } finally { host.close(); pool.shutdownNow(); }
    }
    private void exchange(boolean verified) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2); CompletableFuture<String> endpoint = new CompletableFuture<>();
        CompletableFuture<String> hostCode = new CompletableFuture<>(), guestCode = new CompletableFuture<>();
        // A one-sided confirmation is insufficient: the declining guest must gate both captures.
        LanSyncSession.Review hostReview = review(endpoint, hostCode, guestCode, true), guestReview = review(endpoint, guestCode, hostCode, verified);
        LanSyncSession host = new LanSyncSession(ae, hostReview), guest = new LanSyncSession(be, guestReview);
        Future<?> waiting = pool.submit(() -> { try { host.run(true, "127.0.0.1"); } catch (Exception e) { android.util.Log.e("LanSyncTest", "Host stopped", e); if (verified) throw new RuntimeException(e); } });
        try {
            String address = endpoint.get(15, TimeUnit.SECONDS);
            Future<?> joining = pool.submit(() -> { try { guest.run(false, address); } catch (Exception e) { android.util.Log.e("LanSyncTest", "Guest stopped", e); if (verified) throw new RuntimeException(e); } });
            joining.get(30, TimeUnit.SECONDS); waiting.get(30, TimeUnit.SECONDS);
            assertEquals(hostCode.get(1, TimeUnit.SECONDS), guestCode.get(1, TimeUnit.SECONDS));
        } finally { host.close(); guest.close(); pool.shutdownNow(); }
    }
    private LanSyncSession.Review review(CompletableFuture<String> endpoint, CompletableFuture<String> mine, CompletableFuture<String> other, boolean verified) {
        return new LanSyncSession.Review() {
            public void listening(String value) { endpoint.complete(value); }
            public boolean verifyPeer(String code) throws Exception { mine.complete(code); assertEquals(code, other.get(10, TimeUnit.SECONDS)); return verified; }
            public SyncDocument resolve(SyncDocument local, SyncDocument remote) throws Exception {
                SyncDocument.Plan plan = new SyncDocument.Plan(local, remote, be.actor());
                while (!plan.conflicts.isEmpty()) plan.choose(plan.conflicts.get(0), 0); return plan.finish();
            }
            public boolean approve(SyncDocument local, SyncDocument remote, SyncDocument merged, boolean receiving) { assertTrue(verified); return true; }
            public void status(String message) { }
        };
    }
}
