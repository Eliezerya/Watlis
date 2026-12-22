# Sync over Wi-Fi or a hotspot

Update Watlis on both devices. Before the first sync, export both collections so you have an independent backup.

## Connect your phone and tablet

1. Connect both devices to the **same Wi-Fi**. Alternatively, turn on a **hotspot** on one device in Android settings and connect the other device to it. Internet is not required.
2. Open Watlis and tap the **Sync icon at the top right → Wi-Fi / hotspot** on both devices. Settings → Sync data also opens this screen.
3. On one device, tap **Host a sync**. If several addresses are offered, choose the Wi-Fi/hotspot interface shared with your other device.
4. On the other device, either tap **Scan host QR** and scan **Show connection QR** on the host, or enter the exact **address:port** (for example, `192.168.43.1:45321`) and tap **Connect & sync**. The last endpoint is remembered for the next connection, and the host reuses its previous port when available.
5. **Security code verification.** By default, compare the security code on both screens and tap **Codes match**. You can tap **Security code: Active** to toggle it to **Security code: OFF (Bypass)**. When turned off, scanning a QR code connects and syncs automatically without stopping for code confirmation.
6. If there are competing edits or possible duplicates, review them on the connecting device. Non-conflicting data syncs automatically without extra approval screens. Keep both screens open until both report completion.

The back arrow or Cancel sync stops the connection. Leaving the sync screen or rotating the device also cancels it; reconnect to continue. Size/position of floating controls and network/importer settings stay device-local.

## What happens to your data?

Wi-Fi, hotspot and Bluetooth use **the same identities, revision tracking, duplicate review and atomic database updates**. Switching transport does not create duplicate titles. Decimal progress and its matching history travel together; Undo still checks the latest eligible change. Concurrent title versions require your choice, not whichever clock or chapter number is highest.

Titles, notes, characters, genres, media types, progress/history and saved thumbnails transfer. Original external image files do not transfer or get deleted. See [conflict and recovery rules](BLUETOOTH_SYNC.md) for the full behavior and transfer limits.

Before applying collection changes, each device saves its previous collection privately in `files/before-bluetooth-sync.json`. The existing filename is deliberately retained for compatibility and is used by **both** transports. Export this latest pre-sync backup using the action on the sync screen if you need to retain it.

If the connection fails after one device applies the result, reconnect. The existing revision protocol makes retries idempotent; a failed connection is not reported as successful.

## Security and performance

- Local private IPv4 addresses only. No cloud, DNS discovery, automatic hotspot changes, background scanning, or startup networking.
- TLS 1.3 encrypts the transfer. Each installation uses a private signing key in Android Keystore. Self-signed pairing keys are authenticated by your **mandatory comparison of the 128-bit code** derived from both certificates and fresh session nonces. These are not publicly certified identities: do not approve without comparing both screens.
- Collection capture/encoding, network I/O and key creation run on a worker thread, only after you start sync. No added runtime libraries or database migration.
- One peer per host session. Hosting expires after one minute; connection attempts time out; existing transfer and review limits still apply.
- Android 17+ asks for local-network access when starting Wi-Fi/hotspot sync. Denying it leaves Bluetooth available. See Android's [local-network permission guidance](https://developer.android.com/privacy-and-security/local-network-permission).
- TLS signing uses the Android Keystore digest options required by the platform TLS provider; see [KeyGenParameterSpec.Builder](https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec.Builder#setDigests(java.lang.String...)).

## If it cannot connect

Check the exact host address/port and start hosting again if it expired. Both devices must be on the same reachable local network. Guest Wi-Fi/client isolation, VPN routing, or hotspot manufacturer restrictions can block direct connections. Try hosting on the other device, use your own hotspot, or fall back to Bluetooth. IPv6-only networks are not supported in this version.

Physical phone/tablet Wi-Fi, hotspot and Android 17 permission behavior still require device testing. Emulator tests alone cannot verify every router or manufacturer's networking restrictions.
