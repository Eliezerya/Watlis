package com.watlis.app;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

@RunWith(AndroidJUnit4.class)
public class SyncQrInstrumentedTest {
    @Test public void qrPayloadRoundTripsOnlyAValidatedLocalEndpoint() throws Exception {
        String endpoint = "192.168.43.1:45321";
        assertEquals(endpoint, SyncQr.endpoint(SyncQr.payload(endpoint)));
        try {
            SyncQr.endpoint(SyncQr.payload("8.8.8.8:443"));
            fail("Internet endpoints must not be accepted by a sync QR code.");
        } catch (java.io.IOException expected) { }
    }
}
