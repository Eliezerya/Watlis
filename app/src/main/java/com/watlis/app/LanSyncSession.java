package com.watlis.app;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import com.watlis.app.data.SyncEngine;
import java.io.*;
import java.math.BigInteger;
import java.net.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;
import javax.security.auth.x500.X500Principal;

/** Local IPv4 + mutually authenticated TLS keys, explicitly verified by matching codes on both screens. */
final class LanSyncSession implements AutoCloseable {
    interface Review extends BluetoothSyncSession.Review {
        boolean verifyPeer(String code) throws Exception;
        void listening(String address);
    }
    private final SyncEngine engine;
    private final Review review;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private ScheduledFuture<?> timeout;
    private volatile Socket socket;
    private volatile ServerSocket server;
    private volatile boolean closed;
    LanSyncSession(SyncEngine engine, Review review) { this.engine = engine; this.review = review; }

    void run(boolean hosting, String address) throws Exception { run(hosting, address, 0); }

    void run(boolean hosting, String address, int preferredPort) throws Exception {
        try {
            deadline(60); review.status("Preparing an encrypted local connection…");
            SSLContext tls = tlsContext(); check();
            SSLSocket connected;
            if (hosting) {
                InetAddress bind = localAddress(address);
                SSLServerSocket listener = (SSLServerSocket) tls.getServerSocketFactory().createServerSocket();
                synchronized (this) { if (closed) { listener.close(); check(); } server = listener; }
                listener.setReuseAddress(true);
                try { listener.bind(new InetSocketAddress(bind, preferredPort > 0 ? preferredPort : 0), 1); }
                catch (BindException error) {
                    if (preferredPort <= 0) throw error;
                    listener.bind(new InetSocketAddress(bind, 0), 1);
                }
                listener.setSoTimeout(60000);
                listener.setEnabledProtocols(new String[]{"TLSv1.3"}); listener.setNeedClientAuth(true);
                review.listening(bind.getHostAddress() + ":" + listener.getLocalPort());
                connected = (SSLSocket) listener.accept();
                synchronized (this) { if (closed) { connected.close(); check(); } socket = connected; }
                listener.close(); server = null;
                if (!isLocal(connected.getInetAddress())) throw new IOException("Only a local-network device can sync.");
            } else {
                InetSocketAddress endpoint = endpoint(address);
                Socket raw = new Socket();
                synchronized (this) { if (closed) { raw.close(); check(); } socket = raw; }
                review.status("Connecting to " + address + "…"); raw.connect(endpoint, 15000);
                connected = (SSLSocket) tls.getSocketFactory().createSocket(raw, endpoint.getHostString(), endpoint.getPort(), true);
                synchronized (this) { if (closed) { connected.close(); check(); } socket = connected; }
                connected.setUseClientMode(true); connected.setEnabledProtocols(new String[]{"TLSv1.3"});
            }
            connected.setSoTimeout(30000); connected.setTcpNoDelay(true); connected.startHandshake(); check();
            // No library data is captured or sent until both users verify this exact TLS key pair/session.
            DataInputStream in = new DataInputStream(connected.getInputStream());
            DataOutputStream out = new DataOutputStream(connected.getOutputStream());
            byte[] nonce = new byte[32], remoteNonce = new byte[32]; new SecureRandom().nextBytes(nonce);
            out.writeInt(0x574C4E31); out.write(nonce); out.flush();
            if (in.readInt() != 0x574C4E31) throw new IOException("Not a compatible Watlis Wi-Fi sync connection.");
            in.readFully(remoteNonce);
            byte[] own = connected.getSession().getLocalCertificates()[0].getEncoded();
            byte[] peer = connected.getSession().getPeerCertificates()[0].getEncoded();
            String code = verificationCode(hosting ? own : peer, hosting ? peer : own,
                    hosting ? nonce : remoteNonce, hosting ? remoteNonce : nonce);
            connected.setSoTimeout(0); deadline(600);
            if (!review.verifyPeer(code)) throw new IOException("Device verification cancelled. No collection data was shared.");
            check(); out.writeBoolean(true); out.flush();
            review.status("Waiting for the other device to confirm the matching security code…");
            if (!in.readBoolean()) throw new IOException("The other device declined verification.");
            BluetoothSyncSession.exchange(new SyncWire(in, out), engine, review, hosting,
                    () -> deadline(180), () -> deadline(600), this::check);
        } finally { close(); }
    }
    static List<String> localAddresses() throws SocketException {
        List<String> addresses = new ArrayList<>();
        Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
        if (interfaces != null) for (NetworkInterface network : Collections.list(interfaces)) {
            if (!network.isUp() || network.isLoopback()) continue;
            for (InetAddress address : Collections.list(network.getInetAddresses()))
                if (address instanceof Inet4Address && !address.isLoopbackAddress() && isLocal(address)) addresses.add(address.getHostAddress());
        }
        Collections.sort(addresses); return addresses;
    }
    static InetSocketAddress endpoint(String text) throws IOException {
        String[] parts = text.trim().split(":", -1);
        if (parts.length != 2) throw new IOException("Enter the host address and port, for example 192.168.43.1:45321.");
        int port;
        try { port = Integer.parseInt(parts[1]); } catch (NumberFormatException error) { throw new IOException("Invalid port."); }
        if (port < 1 || port > 65535) throw new IOException("Port must be between 1 and 65535.");
        return new InetSocketAddress(localAddress(parts[0]), port);
    }
    private static InetAddress localAddress(String text) throws IOException {
        String[] parts = text.split("\\.", -1); byte[] bytes = new byte[4];
        if (parts.length != 4) throw new IOException("Use the local IPv4 address shown on the host device.");
        for (int i = 0; i < 4; i++) {
            if (!parts[i].matches("[0-9]{1,3}")) throw new IOException("Invalid local IPv4 address.");
            int n = Integer.parseInt(parts[i]); if (n > 255) throw new IOException("Invalid local IPv4 address."); bytes[i] = (byte) n;
        }
        InetAddress address = InetAddress.getByAddress(bytes);
        if (!isLocal(address)) throw new IOException("Use a private Wi-Fi or hotspot address, not an internet address.");
        return address;
    }
    private static boolean isLocal(InetAddress address) { return address instanceof Inet4Address &&
            (address.isSiteLocalAddress() || address.isLinkLocalAddress() || address.isLoopbackAddress()); }
    static String verificationCode(byte[] host, byte[] guest, byte[] hostNonce, byte[] guestNonce) throws GeneralSecurityException, IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(); DataOutputStream data = new DataOutputStream(bytes);
        data.writeUTF("Watlis LAN pairing v1");
        for (byte[] part : new byte[][]{host, guest, hostNonce, guestNonce}) { data.writeInt(part.length); data.write(part); }
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()); StringBuilder code = new StringBuilder();
        for (int i = 0; i < 16; i++) { if (i > 0 && i % 2 == 0) code.append(' '); code.append(String.format(Locale.ROOT, "%02X", hash[i] & 255)); }
        return code.toString();
    }
    private static synchronized SSLContext tlsContext() throws Exception {
        String alias = "watlis-local-sync-tls-v2";
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore"); keys.load(null);
        if (!keys.containsAlias(alias)) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
            long now = System.currentTimeMillis();
            generator.initialize(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    // Conscrypt hashes TLS signatures itself, then asks Keystore for NONEwithECDSA.
                    .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                    .setCertificateSubject(new X500Principal("CN=Watlis local sync"))
                    .setCertificateSerialNumber(BigInteger.ONE).setCertificateNotBefore(new Date(now - 86400000L))
                    .setCertificateNotAfter(new Date(now + 315360000000L)).build()); generator.generateKeyPair();
        }
        PrivateKey key = (PrivateKey) keys.getKey(alias, null);
        X509Certificate certificate = (X509Certificate) keys.getCertificate(alias);
        X509ExtendedKeyManager manager = new X509ExtendedKeyManager() {
            public String[] getClientAliases(String type, Principal[] issuers) { return new String[]{alias}; }
            public String chooseClientAlias(String[] types, Principal[] issuers, Socket socket) { return alias; }
            public String[] getServerAliases(String type, Principal[] issuers) { return new String[]{alias}; }
            public String chooseServerAlias(String type, Principal[] issuers, Socket socket) { return type.startsWith("EC") ? alias : null; }
            public X509Certificate[] getCertificateChain(String name) { return new X509Certificate[]{certificate}; }
            public PrivateKey getPrivateKey(String name) { return key; }
        };
        X509TrustManager pairingTrust = new X509TrustManager() {
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            public void checkClientTrusted(X509Certificate[] chain, String type) throws java.security.cert.CertificateException { checkKey(chain); }
            public void checkServerTrusted(X509Certificate[] chain, String type) throws java.security.cert.CertificateException { checkKey(chain); }
            private void checkKey(X509Certificate[] chain) throws java.security.cert.CertificateException {
                if (chain == null || chain.length != 1 || !"EC".equals(chain[0].getPublicKey().getAlgorithm()))
                    throw new java.security.cert.CertificateException("Expected a Watlis pairing key.");
                try { chain[0].verify(chain[0].getPublicKey()); }
                catch (GeneralSecurityException error) { throw new java.security.cert.CertificateException("Invalid pairing key.", error); }
                // Identity is NOT implicitly trusted: verifyPeer gates all collection data on the code comparison.
            }
        };
        SSLContext context = SSLContext.getInstance("TLSv1.3"); context.init(new KeyManager[]{manager}, new TrustManager[]{pairingTrust}, new SecureRandom());
        return context;
    }
    private void check() throws IOException { if (closed || Thread.currentThread().isInterrupted()) throw new IOException("Sync stopped or timed out. Reconnect to retry."); }
    private synchronized void deadline(int seconds) {
        if (closed) return; if (timeout != null) timeout.cancel(false); timeout = timer.schedule(this::close, seconds, TimeUnit.SECONDS);
    }
    @Override public synchronized void close() {
        closed = true; if (timeout != null) timeout.cancel(false); timer.shutdownNow();
        try { if (server != null) server.close(); } catch (IOException ignored) { }
        try { if (socket != null) socket.close(); } catch (IOException ignored) { }
    }
}
