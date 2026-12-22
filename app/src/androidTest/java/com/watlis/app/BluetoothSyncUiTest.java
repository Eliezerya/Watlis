package com.watlis.app;

import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.NoMatchingViewException;
import androidx.test.espresso.matcher.RootMatchers;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;

import com.google.android.material.textfield.TextInputEditText;
import com.watlis.app.data.SyncDocument;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(AndroidJUnit4.class)
public class BluetoothSyncUiTest {
    @Test public void compactHomeHeaderHasTopRightSyncAndArrowReturnsToList() throws Exception {
        try (ActivityScenario<MainActivity> main = ActivityScenario.launch(MainActivity.class)) {
            onView(withContentDescription("Sync data")).check(matches(isDisplayed()));
            onView(withContentDescription("Sync data")).check((view, error) -> {
                assertNull(error); Rect bounds = new Rect(); view.getGlobalVisibleRect(bounds);
                float density = view.getResources().getDisplayMetrics().density;
                assertTrue(bounds.centerX() > view.getResources().getDisplayMetrics().widthPixels * .75f);
                assertTrue(bounds.height() >= 48 * density - 1);
            });
            screenshot("compact-home-header.png");
            onView(withContentDescription("Sync data")).perform(click());
            onView(withText("Same Wi-Fi, or your own hotspot")).check(matches(isDisplayed()));
            int[] tabHeight = {0};
            onView(withText("Wi-Fi / hotspot")).check((view, error) -> { assertNull(error); tabHeight[0] = view.getHeight(); });
            onView(withText("Bluetooth")).check((view, error) -> { assertNull(error); assertEquals(tabHeight[0], view.getHeight()); });
            screenshot("wifi-sync-preview.png");
            onView(withContentDescription("Back from sync")).perform(scrollTo(), click());
            onView(withContentDescription("Search your titles")).check(matches(isDisplayed()));
        }
    }
    @Test public void wifiFormRetainsAddressAndHostingCanBeCancelled() throws Exception {
        Intent intent = new Intent(InstrumentationRegistry.getInstrumentation().getTargetContext(), BluetoothSyncActivity.class).putExtra("transport", "wifi");
        try (ActivityScenario<BluetoothSyncActivity> scenario = ActivityScenario.launch(intent)) {
            onView(isAssignableFrom(TextInputEditText.class)).perform(scrollTo(), replaceText("8.8.8.8:443"), closeSoftKeyboard());
            onView(withText("Connect & sync")).perform(scrollTo(), click());
            onView(withText("Use a private Wi-Fi or hotspot address, not an internet address.")).check(matches(isDisplayed()));
            onView(isAssignableFrom(TextInputEditText.class)).perform(replaceText("192.168.43.1:45321"), closeSoftKeyboard());
            scenario.recreate();
            onView(isAssignableFrom(TextInputEditText.class)).perform(scrollTo()).check(matches(withText("192.168.43.1:45321")));
            onView(withText("Host a sync")).perform(scrollTo(), click());
            List<String> addresses = LanSyncSession.localAddresses();
            if (addresses.size() > 1) {
                waitText("Choose Wi-Fi / hotspot address"); onView(withText(addresses.get(0))).perform(click());
            }
            long until = System.currentTimeMillis() + 10000;
            while (System.currentTimeMillis() < until) {
                try { onView(withText(startsWith("Waiting for the other device. Enter"))).perform(scrollTo()).check(matches(isDisplayed())); break; }
                catch (NoMatchingViewException | AssertionError ignored) { Thread.sleep(80); }
            }
            onView(withText(startsWith("Waiting for the other device. Enter"))).check(matches(isDisplayed()));
            screenshot("wifi-host-waiting.png");
            onView(withText("Cancel sync")).perform(scrollTo(), click());
            onView(withText("Bluetooth")).perform(scrollTo(), click());
            onView(withText("Pair once. Review before applying.")).check(matches(isDisplayed()));
        }
    }
    @Test public void pairingCodeRequiresExplicitConfirmationAndCanBeCancelled() throws Exception {
        ExecutorService worker = Executors.newSingleThreadExecutor();
        AtomicReference<BluetoothSyncActivity> activity = new AtomicReference<>();
        try (ActivityScenario<BluetoothSyncActivity> scenario = ActivityScenario.launch(BluetoothSyncActivity.class)) {
            scenario.onActivity(a -> { activity.set(a); busy(a, true); });
            Future<Boolean> result = worker.submit(() -> activity.get().verifyPeer("ABCD 1234 EFGH 5678 90AB CDEF 1234 5678"));
            waitText("Compare security codes"); screenshot("wifi-security-code.png"); assertFalse(result.isDone());
            onView(withText("Cancel")).perform(click()); assertFalse(result.get(5, TimeUnit.SECONDS));
        } finally { worker.shutdownNow(); }
    }
    @Test public void securityCodeCanBeTurnedOffToBypassConfirmation() throws Exception {
        try (ActivityScenario<BluetoothSyncActivity> scenario = ActivityScenario.launch(BluetoothSyncActivity.class)) {
            onView(withText("Security code: Active")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("Security code: Active")).perform(click());
            onView(withText("Security code: OFF (Bypass)")).check(matches(isDisplayed()));
            AtomicReference<BluetoothSyncActivity> activity = new AtomicReference<>();
            scenario.onActivity(a -> { activity.set(a); busy(a, true); });
            assertTrue(activity.get().verifyPeer("ABCD 1234 EFGH 5678"));
        }
    }
    @Test public void settingsOpensSyncInstructionsAndBackWithoutChangingCollection() throws Exception {
        try (ActivityScenario<MainActivity> main = ActivityScenario.launch(MainActivity.class)) {
            long until = System.currentTimeMillis() + 10000; boolean ready = false;
            while (System.currentTimeMillis() < until) {
                try { onView(withText("+ Add")).check(matches(isDisplayed())); ready = true; break; }
                catch (NoMatchingViewException | AssertionError ignored) { Thread.sleep(80); }
            }
            assertTrue(ready); onView(withContentDescription("Open navigation drawer")).perform(click());
            onView(allOf(withText("Settings"), isClickable())).perform(scrollTo(), click());
            onView(allOf(withText("Sync data"), isClickable())).perform(scrollTo(), click());
            onView(withText("Bluetooth")).perform(scrollTo(), click());
            onView(withText("Your collection, on both devices")).check(matches(isDisplayed()));
            onView(withText("Pair once. Review before applying.")).check(matches(isDisplayed()));
            screenshot("bluetooth-sync-preview.png");
            onView(withText("Export pre-sync recovery backup")).perform(scrollTo()).check(matches(isDisplayed()));
            screenshot("bluetooth-sync-lower.png");
            onView(withContentDescription("Back from sync")).perform(scrollTo()); screenshot("bluetooth-sync-preview.png");
            onView(withContentDescription("Back from sync")).perform(click());
            onView(withText("Your devices")).check(matches(isDisplayed()));
        }
    }
    @Test public void rotationKeepsSafeIdleScreenAndRecoveryActionFits() throws Exception {
        try (ActivityScenario<BluetoothSyncActivity> scenario = ActivityScenario.launch(BluetoothSyncActivity.class)) {
            scenario.recreate(); onView(withText("Bluetooth sync")).check(matches(isDisplayed()));
            onView(withText("Show paired devices")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("Export pre-sync recovery backup")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withContentDescription("Back from sync")).perform(scrollTo()).check(matches(isDisplayed()));
        }
    }
    @Test public void conflictChoiceAndFinalApprovalAreReadableAndCancelable() throws Exception {
        SyncDocument local = fixture("phone", 24.5), remote = fixture("tablet", 12.25);
        AtomicReference<BluetoothSyncActivity> activity = new AtomicReference<>();
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try (ActivityScenario<BluetoothSyncActivity> scenario = ActivityScenario.launch(BluetoothSyncActivity.class)) {
            scenario.onActivity(a -> { activity.set(a); busy(a, true); });
            Future<SyncDocument> merged = worker.submit(() -> activity.get().resolve(local, remote));
            waitText("Both devices changed this"); onView(withText("Keep other device")).perform(scrollTo()); screenshot("bluetooth-sync-conflict.png");
            onView(withText("Keep other device")).perform(click());
            SyncDocument result = merged.get(10, TimeUnit.SECONDS);
            assertEquals(12.25, result.records.get("m:fixture").data.getJSONObject("progress").getDouble("currentProgress"), 0);
            Future<Boolean> approval = worker.submit(() -> activity.get().approve(local, remote, result, true));
            waitText("Review sync"); onView(withText("Approve & sync")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("Cancel")).perform(click()); assertFalse(approval.get(10, TimeUnit.SECONDS));
            Future<?> interrupted = worker.submit(() -> { try { activity.get().resolve(local, remote); fail("Expected cancellation"); } catch (
                    IOException expected) { } catch (Exception e) { throw new RuntimeException(e); } });
            waitText("Both devices changed this"); scenario.recreate(); interrupted.get(10, TimeUnit.SECONDS);
            onView(withText("Bluetooth sync")).check(matches(isDisplayed()));
        } finally { worker.shutdownNow(); }
    }
    private void waitText(String value) throws Exception {
        long until = System.currentTimeMillis() + 10000;
        while (System.currentTimeMillis() < until) {
            try { onView(withText(value)).inRoot(RootMatchers.isDialog()).check(matches(isDisplayed())); return; }
            catch (NoMatchingViewException | AssertionError ignored) { Thread.sleep(60); }
        }
        fail("Missing sync UI: " + value);
    }
    private void busy(BluetoothSyncActivity activity, boolean value) {
        try { Field field = BluetoothSyncActivity.class.getDeclaredField("busy"); field.setAccessible(true); field.setBoolean(activity, value); }
        catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }
    private SyncDocument fixture(String device, double progress) throws Exception {
        SyncDocument document = new SyncDocument();
        Map<String, Long> revision = Collections.singletonMap(device, 1L);
        JSONObject data = new JSONObject().put("title", "Conflict preview").put("type", "t:manga")
                .put("genreIds", new JSONArray()).put("characters", new JSONArray()).put("progressHistory", new JSONArray())
                .put("coverPositionX", .5).put("coverPositionY", .5).put("coverZoom", 1).put("releaseStatus", "ongoing")
                .put("progress", new JSONObject().put("currentProgress", progress).put("trackingStatus", "reading").put("notes", "A complete note from " + device));
        document.records.put("m:fixture", new SyncDocument.Record("m:fixture", "Conflict preview", data, revision));
        document.records.put("t:manga", new SyncDocument.Record("t:manga", "Manga", new JSONObject().put("name", "Manga").put("usesEpisodes", false), revision));
        return document;
    }
    private void screenshot(String name) throws Exception {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync(); Thread.sleep(300);
        Bitmap image = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        if (image == null) return;
        try (OutputStream stream = new FileOutputStream(new File(
                InstrumentationRegistry.getInstrumentation().getTargetContext().getExternalFilesDir(null), name))) {
            image.compress(Bitmap.CompressFormat.PNG, 100, stream);
        } finally { image.recycle(); }
    }
}
