package com.watlis.app;

import android.net.Uri;
import java.io.IOException;

/** Small, explicit QR payload for starting a local Watlis sync connection. */
final class SyncQr {
    private static final String SCHEME = "watlis-sync";

    private SyncQr() { }

    static String payload(String endpoint) {
        return SCHEME + "://connect?endpoint=" + Uri.encode(endpoint);
    }

    static String endpoint(String value) throws IOException {
        Uri uri = Uri.parse(value == null ? "" : value.trim());
        if (!SCHEME.equals(uri.getScheme()) || !"connect".equals(uri.getHost()))
            throw new IOException("This is not a Watlis sync QR code.");
        String endpoint = uri.getQueryParameter("endpoint");
        if (endpoint == null || endpoint.trim().isEmpty()) throw new IOException("The sync QR code has no host address.");
        LanSyncSession.endpoint(endpoint);
        return endpoint.trim();
    }
}
