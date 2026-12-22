package com.watlis.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.google.zxing.BarcodeFormat;
import com.watlis.app.data.SyncDocument;
import com.watlis.app.data.SyncEngine;
import com.watlis.app.data.WatlisDatabase;
import com.watlis.app.data.WatlisRepository;
import com.journeyapps.barcodescanner.BarcodeEncoder;
import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanOptions;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Foreground-only sync. Leaving this screen cancels the connection, not already committed data. */
public final class BluetoothSyncActivity extends AppCompatActivity implements LanSyncSession.Review {
    private static final int BG = Color.rgb(16, 20, 18), CARD = Color.rgb(27, 33, 29), BORDER = Color.rgb(48, 57, 50),
            TEXT = Color.rgb(243, 246, 241), MUTED = Color.rgb(166, 176, 168), ACCENT = Color.rgb(199, 237, 154);
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private SyncEngine engine;
    private BluetoothAdapter adapter;
    private LinearLayout page, devices;
    private TextView status, cancel, refresh;
    private volatile BluetoothSyncSession session;
    private volatile LanSyncSession lanSession;
    private LinearLayout bluetoothControls, networkControls;
    private TextView bluetoothTab, networkTab, hostAddress, hostButton, connectButton, scanButton, qrButton, securityCodeButton;
    private TextInputEditText joinAddress;
    private ActivityResultLauncher<String> networkPermission;
    private Runnable pendingNetworkAction;
    private boolean networkMode, findingAddresses;
    private volatile CompletableFuture<Integer> decision;
    private Future<?> task;
    private boolean busy;
    private AlertDialog activeDialog;
    private ActivityResultLauncher<String> permission;
    private ActivityResultLauncher<Intent> enable;
    private ActivityResultLauncher<String> recoveryExport;
    private ActivityResultLauncher<ScanOptions> qrScanner;

    private static final String SYNC_PREFS = "sync_connection";
    private static final String LAST_ENDPOINT = "last_lan_endpoint";
    private static final String LAST_HOST_PORT = "last_lan_host_port";
    private static final String SECURITY_CODE_ENABLED = "security_code_enabled";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        WatlisDatabase db = WatlisDatabase.get(this);
        WatlisRepository repo = new WatlisRepository(db, CoverStore.get(this));
        engine = new SyncEngine(db, repo, getNoBackupFilesDir(), getFilesDir());
        BluetoothManager manager = getSystemService(BluetoothManager.class); adapter = manager == null ? null : manager.getAdapter();
        permission = registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            if (granted) refreshDevices(); else status.setText(R.string.sync_permission_denied);
        });
        enable = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> refreshDevices());
        networkPermission = registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            Runnable action = pendingNetworkAction; pendingNetworkAction = null;
            if (granted && action != null) {
                // Permission results can arrive before onResume; do not lose the requested Connect action.
                getLifecycle().addObserver(new DefaultLifecycleObserver() {
                    @Override public void onResume(LifecycleOwner owner) { owner.getLifecycle().removeObserver(this); action.run(); }
                });
            } else if (!granted) status("Local network permission is needed for Wi-Fi/hotspot sync. Bluetooth is still available.");
        });
        qrScanner = registerForActivityResult(new ScanContract(), result -> {
            if (result.getContents() == null) return;
            try {
                String address = SyncQr.endpoint(result.getContents());
                joinAddress.setText(address); rememberEndpoint(address);
                status("QR scanned. Connecting to " + address + "…");
                requireNetwork(() -> startLan(false, address));
            } catch (IOException error) { status("Could not use that QR code: " + message(error)); }
        });
        recoveryExport = registerForActivityResult(new ActivityResultContracts.CreateDocument("application/json"), uri -> {
            if (uri == null) return;
            worker.execute(() -> {
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null || !engine.recoveryFile.isFile()) throw new IOException("No pre-sync backup is available yet.");
                    Files.copy(engine.recoveryFile.toPath(), out); status("Pre-sync backup exported. Use Import data to restore it if needed.");
                } catch (Exception e) { status("Could not export recovery backup: " + message(e)); }
            });
        });
        page = column(); page.setPadding(dp(20), dp(16), dp(20), dp(24)); page.setBackgroundColor(BG);
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.addView(page); scroll.setBackgroundColor(BG);
        // Insets belong outside the scroll viewport, otherwise ScrollView can leave its last action clipped.
        FrameLayout frame = new FrameLayout(this); frame.setBackgroundColor(BG);
        frame.addView(scroll, new FrameLayout.LayoutParams(-1, -1)); setContentView(frame);
        ViewCompat.setOnApplyWindowInsetsListener(frame, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom); return insets;
        });
        LinearLayout header = new LinearLayout(this); header.setGravity(Gravity.CENTER_VERTICAL);
        ImageButton back = new AppCompatImageButton(this);
        back.setImageResource(R.drawable.ic_arrow_back); back.setImageTintList(ColorStateList.valueOf(TEXT));
        back.setBackground(new RippleDrawable(ColorStateList.valueOf(0x26FFFFFF), background(CARD), null));
        back.setPadding(dp(12), dp(12), dp(12), dp(12)); back.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        back.setContentDescription("Back from sync"); back.setTooltipText("Back");
        back.setOnClickListener(v -> { if (busy) confirmLeave(); else finish(); });
        header.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView heading = text("Sync data", 23, TEXT, true); heading.setPadding(dp(12), 0, 0, 0);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1)); add(page, header, 12);
        add(page, text("Your collection, on both devices", 15, ACCENT, false), 14);
        LinearLayout tabs = new LinearLayout(this);
        networkTab = button("Wi-Fi / hotspot", () -> selectMode(true)); bluetoothTab = button("Bluetooth", () -> selectMode(false));
        tabs.addView(networkTab, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams tabSpace = new LinearLayout.LayoutParams(0, -1, 1); tabSpace.leftMargin = dp(8);
        tabs.addView(bluetoothTab, tabSpace); add(page, tabs, 16);
        bluetoothControls = column(); add(page, bluetoothControls, 0);
        add(bluetoothControls, text("Bluetooth sync", 18, TEXT, true), 10);
        LinearLayout instructions = card();
        add(instructions, text("Pair once. Review before applying.", 17, TEXT, true), 10);
        add(instructions, text("1. Pair your phone and tablet in Android Bluetooth settings.\n2. Open this screen in Watlis on both devices.\n3. Select each other. Tap Wait on one device, then Connect & sync on the other.", 14, MUTED, false), 12);
        add(instructions, text("Competing edits and possible duplicates need your choice. Non-conflicting data syncs automatically without extra approval. Keep this screen open until sync finishes.", 14, MUTED, false), 0);
        add(bluetoothControls, instructions, 16);
        add(bluetoothControls, button("Open Bluetooth settings", () -> {
            if (busy) return;
            try { startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); }
            catch (ActivityNotFoundException e) { status.setText(R.string.sync_settings_unavailable); }
        }), 10);
        refresh = button("Show paired devices", this::requestDevices); add(bluetoothControls, refresh, 16);
        networkControls = card(); add(page, networkControls, 16);
        add(networkControls, text("Same Wi-Fi, or your own hotspot", 18, TEXT, true), 10);
        add(networkControls, text("Connect both devices to the same Wi-Fi. Or turn on a hotspot on one and join it from the other. No internet is needed.\n\nHost on one device, then enter its address on the other. Compare the security code on BOTH screens before approving.", 14, MUTED, false), 14);
        add(networkControls, button("Wi-Fi / hotspot settings", () -> {
            if (busy) return;
            try { startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS)); }
            catch (ActivityNotFoundException error) { status("Open Wi-Fi or hotspot from Android settings."); }
        }), 10);
        securityCodeButton = button(securityCodeButtonText(), this::toggleSecurityCode); add(networkControls, securityCodeButton, 10);
        hostButton = button("Host a sync", () -> requireNetwork(this::chooseHostAddress)); add(networkControls, hostButton, 10);
        hostAddress = text(getString(R.string.sync_host_placeholder), 14, ACCENT, true); hostAddress.setTextIsSelectable(true);
        add(networkControls, hostAddress, 10);
        qrButton = button("Show connection QR", this::showHostQr); qrButton.setVisibility(View.GONE); add(networkControls, qrButton, 16);
        TextInputLayout addressBox = new TextInputLayout(this);
        addressBox.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
        addressBox.setHint("Host address:port"); addressBox.setBoxBackgroundColor(BG);
        joinAddress = new TextInputEditText(addressBox.getContext());
        joinAddress.setSingleLine(true); joinAddress.setTextSize(16); joinAddress.setTextColor(TEXT);
        joinAddress.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        addressBox.addView(joinAddress); add(networkControls, addressBox, 12);
        String rememberedEndpoint = getSharedPreferences(SYNC_PREFS, MODE_PRIVATE).getString(LAST_ENDPOINT, "");
        String restoredEndpoint = state == null ? "" : state.getString("lanAddress", "");
        joinAddress.setText(restoredEndpoint.trim().isEmpty() ? rememberedEndpoint : restoredEndpoint);
        scanButton = button("Scan host QR", this::scanHostQr); add(networkControls, scanButton, 8);
        connectButton = button("Connect & sync", () -> {
            String address = String.valueOf(joinAddress.getText()).trim();
            try { LanSyncSession.endpoint(address); } catch (IOException error) { addressBox.setError(error.getMessage()); return; }
            addressBox.setError(null); rememberEndpoint(address); requireNetwork(() -> startLan(false, address));
        }); add(networkControls, connectButton, 0);
        status = text(state == null ? "Ready when you are. No background scanning or internet upload." : "Previous connection closed. Reconnect safely to continue syncing.", 14, MUTED, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); add(page, status, 16);
        cancel = button("Cancel sync", () -> cancelSession("Sync stopped. If either device already applied changes, reconnect to finish safely."));
        cancel.setVisibility(View.GONE); add(page, cancel, 16);
        devices = column(); add(page, devices, 12);
        add(page, text("What travels", 17, TEXT, true), 8);
        add(page, text("Titles, decimal progress and its history, notes, characters, genres, media types and saved thumbnails. Original local photos and importer settings stay on their device. Existing high-quality originals are kept.", 14, MUTED, false), 16);
        add(page, text("A pre-sync recovery backup is saved privately before collection changes. Export it here if you need the previous version. Sync does not combine two competing note/history versions; you choose one complete title version.", 14, MUTED, false), 12);
        add(page, button("Export pre-sync recovery backup", () -> {
            if (busy) { status.setText(R.string.sync_export_busy); return; }
            if (!engine.recoveryFile.isFile()) { status.setText(R.string.sync_no_recovery); return; }
            recoveryExport.launch("watlis-before-sync.json");
        }), 8);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { if (busy) confirmLeave(); else finish(); }
        });
        selectMode(state == null ? "wifi".equals(getIntent().getStringExtra("transport")) : state.getBoolean("networkMode"));
    }
    private void selectMode(boolean network) {
        if (busy) return; networkMode = network;
        bluetoothControls.setVisibility(network ? View.GONE : View.VISIBLE); networkControls.setVisibility(network ? View.VISIBLE : View.GONE);
        if (devices != null) devices.setVisibility(network ? View.GONE : View.VISIBLE);
        networkTab.setBackground(background(network ? ACCENT : CARD)); networkTab.setTextColor(network ? BG : ACCENT);
        bluetoothTab.setBackground(background(network ? CARD : ACCENT)); bluetoothTab.setTextColor(network ? ACCENT : BG);
        networkTab.setSelected(network); bluetoothTab.setSelected(!network);
    }
    private void requireNetwork(Runnable action) {
        if (busy) return;
        if (Build.VERSION.SDK_INT >= 37 && ContextCompat.checkSelfPermission(this, "android.permission.ACCESS_LOCAL_NETWORK") != PackageManager.PERMISSION_GRANTED) {
            pendingNetworkAction = action; networkPermission.launch("android.permission.ACCESS_LOCAL_NETWORK");
        } else action.run();
    }
    private void chooseHostAddress() {
        if (findingAddresses || busy) return;
        findingAddresses = true; hostButton.setEnabled(false);
        status("Finding this device's local addresses…");
        worker.execute(() -> {
            try {
                List<String> addresses = LanSyncSession.localAddresses();
                runOnUiThread(() -> {
                    findingAddresses = false; hostButton.setEnabled(!busy);
                    if (busy || !networkMode || !getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED) || isFinishing() || isDestroyed()) return;
                    if (addresses.isEmpty()) { status("No local IPv4 address found. Connect to Wi-Fi or enable/join a hotspot, then try again."); return; }
                    if (addresses.size() == 1) startLan(true, addresses.get(0));
                    else new MaterialAlertDialogBuilder(this).setTitle("Choose Wi-Fi / hotspot address")
                            .setItems(addresses.toArray(new String[0]), (dialog, index) -> startLan(true, addresses.get(index)))
                            .setNegativeButton("Cancel", null).show();
                });
            } catch (Exception error) { runOnUiThread(() -> { findingAddresses = false; hostButton.setEnabled(!busy); }); status("Could not read local addresses: " + message(error)); }
        });
    }
    private boolean isSecurityCodeEnabled() {
        return getSharedPreferences(SYNC_PREFS, MODE_PRIVATE).getBoolean(SECURITY_CODE_ENABLED, true);
    }
    private String securityCodeButtonText() {
        return isSecurityCodeEnabled() ? "Security code: Active" : "Security code: OFF (Bypass)";
    }
    private void toggleSecurityCode() {
        if (busy) return;
        boolean next = !isSecurityCodeEnabled();
        getSharedPreferences(SYNC_PREFS, MODE_PRIVATE).edit().putBoolean(SECURITY_CODE_ENABLED, next).apply();
        if (securityCodeButton != null) securityCodeButton.setText(securityCodeButtonText());
        status(next ? "Security code verification is active." : "Security code verification is OFF. Wi-Fi connections will bypass code confirmation.");
    }
    private void startLan(boolean hosting, String address) {
        if (busy || !networkMode || !getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) return;
        busy = true; refresh.setEnabled(false); networkTab.setEnabled(false); bluetoothTab.setEnabled(false);
        hostButton.setEnabled(false); connectButton.setEnabled(false); scanButton.setEnabled(false);
        if (securityCodeButton != null) securityCodeButton.setEnabled(false);
        devices.setVisibility(View.GONE); cancel.setVisibility(View.VISIBLE); joinAddress.setEnabled(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LanSyncSession current = new LanSyncSession(engine, this); lanSession = current;
        int preferredPort = hosting ? getSharedPreferences(SYNC_PREFS, MODE_PRIVATE).getInt(LAST_HOST_PORT, 0) : 0;
        task = worker.submit(() -> {
            try { current.run(hosting, address, preferredPort); }
            catch (Exception error) { if (lanSession == current) status("Sync did not finish: " + message(error)
                    + "\n\nCheck that both devices share Wi-Fi or a hotspot. Guest networks/VPNs may block device connections. Reconnect safely if one device already applied changes."); }
            finally { current.close(); runOnUiThread(() -> { if (lanSession == current) { lanSession = null; idle(); } }); }
        });
    }
    @Override public boolean verifyPeer(String code) throws Exception {
        if (!isSecurityCodeEnabled()) return true;
        return ask("Compare security codes", code + "\n\nBoth screens must show EXACTLY the same code. Compare every group before continuing. If they differ, cancel. No collection data is shared until both devices confirm.",
                "Codes match", null, null) == 0;
    }
    @Override public void listening(String address) {
        rememberHostEndpoint(address);
        runOnUiThread(() -> { if (isDestroyed() || !busy) return; hostAddress.setText(address); qrButton.setVisibility(View.VISIBLE);
            status.setText(getString(R.string.sync_host_waiting, address)); });
    }

    private void scanHostQr() {
        if (busy) return;
        ScanOptions options = new ScanOptions(); options.setDesiredBarcodeFormats(ScanOptions.QR_CODE);
        options.setPrompt("Scan the host QR code"); options.setBeepEnabled(false); options.setOrientationLocked(false);
        qrScanner.launch(options);
    }

    private void showHostQr() {
        if (hostAddress == null) return;
        String endpoint = String.valueOf(hostAddress.getText()).trim();
        try { LanSyncSession.endpoint(endpoint); } catch (IOException error) { status("The host address is not ready: " + message(error)); return; }
        try {
            Bitmap bitmap = new BarcodeEncoder().encodeBitmap(SyncQr.payload(endpoint), BarcodeFormat.QR_CODE, dp(280), dp(280));
            ImageView image = new ImageView(this); image.setImageBitmap(bitmap); image.setBackgroundColor(Color.WHITE);
            image.setPadding(dp(12), dp(12), dp(12), dp(12)); image.setAdjustViewBounds(true);
            LinearLayout body = column(); body.setGravity(Gravity.CENTER_HORIZONTAL); body.setPadding(dp(16), dp(8), dp(16), dp(8));
            add(body, text("Scan this code on the other device. It will fill the address and start connecting.", 14, TEXT, false), 12);
            body.addView(image, new LinearLayout.LayoutParams(dp(304), dp(304)));
            new MaterialAlertDialogBuilder(this).setTitle("Scan to connect").setView(body).setNegativeButton("Close", null).show();
        } catch (Exception error) { status("Could not create the sync QR code: " + message(error)); }
    }

    private void rememberEndpoint(String endpoint) {
        getSharedPreferences(SYNC_PREFS, MODE_PRIVATE).edit().putString(LAST_ENDPOINT, endpoint).apply();
    }

    private void rememberHostEndpoint(String endpoint) {
        try {
            int port = LanSyncSession.endpoint(endpoint).getPort();
            getSharedPreferences(SYNC_PREFS, MODE_PRIVATE).edit().putString(LAST_ENDPOINT, endpoint).putInt(LAST_HOST_PORT, port).apply();
        } catch (IOException ignored) { }
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("networkMode", networkMode); state.putString("lanAddress", String.valueOf(joinAddress.getText())); super.onSaveInstanceState(state);
    }
    private void requestDevices() {
        if (busy) return;
        if (adapter == null) { status.setText(R.string.sync_unsupported); return; }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
            permission.launch(Manifest.permission.BLUETOOTH_CONNECT);
        else refreshDevices();
    }
    @SuppressLint("MissingPermission")
    private void refreshDevices() {
        if (busy || adapter == null || ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return;
        devices.removeAllViews();
        try {
            if (!adapter.isEnabled()) {
                status.setText(R.string.sync_enable);
                add(devices, button("Turn on Bluetooth", () -> enable.launch(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))), 12); return;
            }
            List<BluetoothDevice> bonded = new ArrayList<>(adapter.getBondedDevices());
            bonded.sort(Comparator.comparing(d -> d.getName() == null ? d.getAddress() : d.getName()));
            status.setText(bonded.isEmpty() ? "No paired devices. Pair the other device in Android settings, then tap Show paired devices." : "Choose the phone or tablet running Watlis.");
            for (BluetoothDevice device : bonded) {
                String name = device.getName() == null ? "Paired device" : device.getName();
                LinearLayout card = card(); add(card, text(name, 17, TEXT, true), 4);
                add(card, text(device.getAddress(), 12, MUTED, false), 14);
                add(card, button("Wait for " + name, () -> start(device, true)), 10);
                add(card, button("Connect & sync with " + name, () -> start(device, false)), 0); add(devices, card, 14);
            }
        } catch (SecurityException e) { status.setText(R.string.sync_permission_changed); }
    }
    private void start(BluetoothDevice peer, boolean waiting) {
        if (busy) return;
        busy = true; refresh.setEnabled(false); devices.setVisibility(View.GONE); cancel.setVisibility(View.VISIBLE);
        networkTab.setEnabled(false); bluetoothTab.setEnabled(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        BluetoothSyncSession current = new BluetoothSyncSession(adapter, peer, engine, this); session = current;
        task = worker.submit(() -> {
            try { current.run(waiting); }
            catch (Exception error) {
                if (session == current) status("Sync did not finish: " + message(error) + "\n\nNo partial records are saved. If one device already applied the result, reconnect to finish safely.");
            } finally {
                current.close(); runOnUiThread(() -> { if (session == current) { session = null; idle(); } });
            }
        });
    }
    @Override public SyncDocument resolve(SyncDocument local, SyncDocument remote) throws Exception {
        SyncDocument.Plan plan = new SyncDocument.Plan(local, remote, engine.actor());
        while (!plan.conflicts.isEmpty()) {
            SyncDocument.Conflict conflict = plan.conflicts.get(0);
            int choice = ask(conflict.title(), conflict.here.label + "\n\nChoose the complete version to keep on BOTH devices. Notes, characters, progress and matching history travel together. The other version remains in that device's pre-sync recovery backup.\n\nTHIS DEVICE\n" + describe(conflict.here) + "\n\nOTHER DEVICE\n" + describe(conflict.there),
                    "Keep this device", "Keep other device", null);
            if (choice < 0) throw new IOException("Conflict review cancelled."); plan.choose(conflict, choice);
        }
        Set<String> separate = new HashSet<>(); SyncDocument.Conflict duplicate;
        while ((duplicate = plan.nextDuplicate(separate)) != null) {
            int choice = ask("Possible duplicate: " + duplicate.here.label,
                    "These titles were added independently. Same title and type do not prove they are the same item.\n\nMerge keeps ONE complete version and one identity. Keep both is for genuinely different editions.\n\nTHIS DEVICE\n" + describe(duplicate.here) + "\n\nOTHER DEVICE\n" + describe(duplicate.there),
                    "Merge · use this device", "Merge · use other device", "Keep both titles");
            if (choice < 0) throw new IOException("Duplicate review cancelled.");
            if (choice == 2) { separate.add(duplicate.here.key + duplicate.there.key); separate.add(duplicate.there.key + duplicate.here.key); }
            plan.choose(duplicate, choice);
        }
        SyncDocument merged = plan.finish();
        return merged;
    }
    @Override public boolean approve(SyncDocument local, SyncDocument remote, SyncDocument merged, boolean receiving) throws Exception {
        if (!receiving || !SyncDocument.needsReview(local, remote, engine.actor())) return true;
        Set<String> conflictKeys = SyncDocument.conflictKeys(local, remote, merged, engine.actor());
        int additions = 0, updates = 0, deletions = 0;
        List<SyncDocument.Record> conflicts = new ArrayList<>();
        for (String key : conflictKeys) {
            SyncDocument.Record r = merged.records.get(key);
            if (r == null) throw new IllegalArgumentException("Incomplete conflict proposal.");
            SyncDocument.Record before = local.records.get(r.key);
            if (r.key.startsWith("m:")) { if (r.deleted()) deletions++; else if (before == null || before.deleted()) additions++; else updates++; }
            conflicts.add(r);
        }
        String summary = "Only conflicting records are shown. Non-conflicting records sync automatically.\n\n"
                + additions + " conflicting titles added · " + updates + " updated · " + deletions + " deleted on this device."
                + "\n\nThe other device already reviewed the choices. A private recovery backup protects this device's previous collection.";
        int pages = Math.max(1, (conflicts.size() + 11) / 12), page = 0;
        while (page < pages) {
            StringBuilder details = new StringBuilder();
            for (int i = page * 12; i < Math.min(conflicts.size(), (page + 1) * 12); i++) {
                SyncDocument.Record r = conflicts.get(i), before = local.records.get(r.key);
                details.append("\n\n").append(r.key.startsWith("m:") ? "TITLE: " : "CATEGORY: ").append(r.label)
                        .append("\nBefore on this device\n").append(before == null ? "Not in this collection" : describe(before))
                        .append("\nAfter sync\n").append(describe(r));
            }
            int choice = ask(pages == 1 ? "Review sync" : "Review sync · " + (page + 1) + " / " + pages, summary + details,
                    page + 1 < pages ? "Next conflicts" : "Approve & sync", page > 0 ? "Previous conflicts" : null, null);
            if (choice < 0) return false;
            page += choice == 1 ? -1 : 1;
        }
        return true;
    }
    private int ask(String title, String message, String first, String second, String third) throws Exception {
        CompletableFuture<Integer> answer = new CompletableFuture<>(); decision = answer;
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || !busy || decision != answer || answer.isDone()) { answer.complete(-1); return; }
            LinearLayout body = column(); body.setPadding(dp(20), dp(8), dp(20), dp(20));
            TextView explanation = text(message, 14, TEXT, false); explanation.setTextIsSelectable(true); add(body, explanation, 20);
            MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this).setTitle(title);
            ScrollView scroll = new ScrollView(this) {
                @Override protected void onMeasure(int widthSpec, int heightSpec) {
                    int limit = Math.min(dp(480), (int) (getResources().getDisplayMetrics().heightPixels * .60f));
                    super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(Math.min(limit, MeasureSpec.getSize(heightSpec)), MeasureSpec.AT_MOST));
                }
            };
            scroll.addView(body); builder.setView(scroll).setNegativeButton("Cancel", null);
            activeDialog = builder.create(); AlertDialog dialog = activeDialog;
            int[] selection = {-1};
            String[] labels = { first, second, third };
            for (int i = 0; i < labels.length; i++) if (labels[i] != null) {
                final int choice = i; add(body, button(labels[i], () -> { selection[0] = choice; dialog.dismiss(); }), 10);
            }
            dialog.setOnCancelListener(d -> answer.complete(-1));
            dialog.setOnDismissListener(d -> { if (activeDialog == dialog) activeDialog = null; answer.complete(selection[0]); });
            dialog.show(); if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawable(background(CARD));
        });
        try { return answer.get(10, TimeUnit.MINUTES); }
        finally { if (decision == answer) decision = null; }
    }
    static String describe(SyncDocument.Record r) {
        if (r.deleted()) return "Deleted";
        JSONObject value = r.data;
        if (!r.key.startsWith("m:")) return value.optString("name") + (r.key.startsWith("g:") ? " · " + value.optString("color") : value.optBoolean("usesEpisodes") ? " · Episodes" : " · Chapters");
        JSONObject p = value.optJSONObject("progress");
        StringBuilder text = new StringBuilder(value.optString("title")).append("\nType: ").append(value.optString("type").replaceFirst("^t:", ""));
        if (p != null) text.append("\nProgress: ").append(p.opt("currentProgress")).append(" · ").append(p.optString("trackingStatus").replace('_', ' '))
                .append("\nRating: ").append(p.has("rating") ? p.opt("rating") : "Unrated").append("\nNotes: ").append(p.optString("notes", "—"));
        text.append("\nRelease: ").append(value.optString("releaseStatus")).append("\nFavorite: ").append(value.optBoolean("isFavorite") ? "Yes" : "No")
                .append("\nGenres: ").append(value.optJSONArray("genreIds"))
                .append("\nCover: ").append(value.has("coverImage") ? "Included reference" : "None")
                .append(" · position ").append(value.opt("coverPositionX")).append(", ").append(value.opt("coverPositionY")).append(" · zoom ").append(value.opt("coverZoom"));
        JSONObject story = value.optJSONObject("storyMemory");
        if (story != null) {
            String[] keys = { "mainCharacterName", "storySummary", "lastStoryPoint", "importantNotes" };
            String[] labels = { "Main character", "Story reminder", "Where I left off", "Important notes" };
            for (int i = 0; i < keys.length; i++) if (story.has(keys[i])) text.append('\n').append(labels[i]).append(": ").append(story.optString(keys[i]));
        }
        JSONArray chars = value.optJSONArray("characters");
        if (chars != null) for (int i = 0; i < chars.length(); i++) {
            JSONObject c = chars.optJSONObject(i); if (c != null) text.append("\nCharacter: ").append(c.optString("name")).append(" · ").append(c.optString("role"))
                    .append("\n").append(c.optString("description")).append(c.has("image") ? " [image]" : "");
        }
        JSONArray history = value.optJSONArray("progressHistory");
        text.append("\nHistory entries: ").append(history == null ? 0 : history.length());
        if (history != null && history.length() > 0) {
            JSONObject last = history.optJSONObject(history.length() - 1);
            text.append("\nLatest: ").append(last.optString("kind")).append(' ').append(last.opt("from")).append(" → ").append(last.opt("to"));
        }
        return text.toString();
    }
    @Override public void status(String message) { runOnUiThread(() -> { if (!isDestroyed()) status.setText(message); }); }
    private void confirmLeave() {
        new MaterialAlertDialogBuilder(this).setTitle("Stop sync?")
                .setMessage("Changes already committed on a device stay saved. You can reconnect safely to finish.")
                .setNegativeButton("Keep syncing", null).setPositiveButton("Stop & leave", (d,w) -> { cancelSession("Sync stopped."); finish(); }).show();
    }
    private void cancelSession(String message) {
        BluetoothSyncSession old = session; session = null; if (old != null) old.close();
        LanSyncSession oldLan = lanSession; lanSession = null; if (oldLan != null) oldLan.close();
        CompletableFuture<Integer> pending = decision; if (pending != null) pending.complete(-1);
        if (task != null) task.cancel(true);
        if (activeDialog != null) activeDialog.dismiss(); idle(); status.setText(message);
    }
    private void idle() {
        busy = false; refresh.setEnabled(true); cancel.setVisibility(View.GONE); devices.setVisibility(networkMode ? View.GONE : View.VISIBLE);
        networkTab.setEnabled(true); bluetoothTab.setEnabled(true); joinAddress.setEnabled(true);
        hostButton.setEnabled(!findingAddresses); connectButton.setEnabled(true); scanButton.setEnabled(true); qrButton.setVisibility(View.GONE);
        if (securityCodeButton != null) securityCodeButton.setEnabled(true);
        hostAddress.setText(R.string.sync_host_placeholder);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    @Override protected void onStop() {
        super.onStop(); if (busy) cancelSession("Connection stopped because this screen was left. Reconnect safely to continue.");
    }
    @Override protected void onDestroy() {
        if (session != null || lanSession != null) cancelSession("Connection stopped."); worker.shutdownNow(); super.onDestroy();
    }
    private static String message(Throwable error) { return error.getMessage() == null ? "Connection closed or timed out. Check the connection on both devices." : error.getMessage(); }
    private LinearLayout column() { LinearLayout layout = new LinearLayout(this); layout.setOrientation(LinearLayout.VERTICAL); return layout; }
    private LinearLayout card() { LinearLayout view = column(); view.setPadding(dp(16), dp(16), dp(16), dp(16)); view.setBackground(background(CARD)); return view; }
    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this); view.setText(value); view.setTextSize(size); view.setTextColor(color); view.setLineSpacing(dp(3), 1);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD); return view;
    }
    private TextView button(String label, Runnable action) {
        TextView view = text(label, 14, ACCENT, true); view.setGravity(Gravity.CENTER); view.setMinHeight(dp(48));
        view.setPadding(dp(14), dp(12), dp(14), dp(12)); view.setBackground(background(CARD)); view.setFocusable(true);
        view.setOnClickListener(v -> action.run()); view.setContentDescription(label); return view;
    }
    private GradientDrawable background(int color) { GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(16)); d.setStroke(dp(1), BORDER); return d; }
    private void add(LinearLayout parent, View view, int bottom) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2); params.bottomMargin = dp(bottom); parent.addView(view, params);
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
