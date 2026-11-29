package com.pandxsah.tvhome;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;
import javax.security.auth.x500.X500Principal;

/** Separate HTTPS-only launcher remote. No presentation, shell, files, or install routes. */
final class PhoneRemote {
    private static final int[] PORTS = {8443, 8444, 8445, 18443, 28443};
    private static volatile int PORT = 8443;
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Map<String, Long> sessions = new ConcurrentHashMap<>();
    private static final Map<String, Long> lastCommand = new ConcurrentHashMap<>();
    private static final Set<String> admins = ConcurrentHashMap.newKeySet();   // tokens paired with admin rights
    private static volatile boolean pairAdmin;
    private static final long REMOTE_TTL = 30L * 86400000L, ADMIN_TTL = 7L * 86400000L;   // wall-clock, kept across TV restarts
    private static Context appCtx;
    private static boolean loaded;

    private static String hash(String token) {
        try {
            return android.util.Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)),
                    android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE);
        } catch (Exception e) { return "x" + token.hashCode(); }
    }

    /** Sessions are stored as token hashes, so the stored list cannot be used to log in. */
    private static synchronized void load(Context c) {
        if (loaded) return;
        loaded = true;
        java.util.Set<String> saved = c.getSharedPreferences("phone_remote", 0).getStringSet("sessions", null);
        if (saved == null) return;
        long now = System.currentTimeMillis();
        for (String line : saved) {
            String[] p = line.split("\\|");
            if (p.length != 3) continue;
            try {
                long exp = Long.parseLong(p[1]);
                if (exp < now) continue;
                sessions.put(p[0], exp);
                if ("1".equals(p[2])) admins.add(p[0]);
            } catch (NumberFormatException ignored) { }
        }
    }

    private static synchronized void save() {
        if (appCtx == null) return;
        java.util.Set<String> out = new java.util.HashSet<>();
        for (Map.Entry<String, Long> e : sessions.entrySet())
            out.add(e.getKey() + "|" + e.getValue() + "|" + (admins.contains(e.getKey()) ? "1" : "0"));
        appCtx.getSharedPreferences("phone_remote", 0).edit().putStringSet("sessions", out).apply();
    }
    private static volatile SSLServerSocket server;
    private static volatile boolean starting;
    private static volatile String status = "Off", fingerprint = "", pin = "";
    private static long pairUntil, lockedUntil;
    private static int attempts;
    private static ThreadPoolExecutor workers;
    private static final String ALIAS = "tvhome.phone.remote.tls3";   // v3: every digest/padding Conscrypt may ask the keystore for
    private static final String OLD_ALIAS = "tvhome.phone.remote.tls";
    private static final String OLD_ALIAS2 = "tvhome.phone.remote.tls2";
    private static volatile String lastTlsError = "";

    static boolean enabled(Context c) { return c.getSharedPreferences("phone_remote", 0).getBoolean("enabled", false); }

    static synchronized void ensure(Context c) {
        appCtx = c.getApplicationContext(); load(appCtx);
        if (!enabled(c) || starting || server != null) return;
        starting = true; status = "Starting HTTPS…";
        new Thread(() -> {
            SSLServerSocket created = null;
            try {
                KeyStore keys = KeyStore.getInstance("AndroidKeyStore"); keys.load(null);
                if (keys.containsAlias(OLD_ALIAS)) keys.deleteEntry(OLD_ALIAS);
                if (keys.containsAlias(OLD_ALIAS2)) keys.deleteEntry(OLD_ALIAS2);   // replace the rc2 key with one that has broader purposes
                boolean regen = !keys.containsAlias(ALIAS);
                if (!regen) {
                    try {
                        java.security.cert.X509Certificate existing = (java.security.cert.X509Certificate) keys.getCertificate(ALIAS);
                        if (existing.getNotAfter().getTime() < System.currentTimeMillis() + 7L * 86400000L) { keys.deleteEntry(ALIAS); regen = true; }
                    } catch (Exception e) { keys.deleteEntry(ALIAS); regen = true; }
                }
                if (regen) {
                    KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA", "AndroidKeyStore");
                    gen.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY
                            | KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                            .setKeySize(2048)
                            .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA1, KeyProperties.DIGEST_SHA224,
                                    KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                            .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, KeyProperties.SIGNATURE_PADDING_RSA_PSS)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE, KeyProperties.ENCRYPTION_PADDING_RSA_PKCS1)
                            .setRandomizedEncryptionRequired(false)   // required to allow NoPadding; the key is only used for TLS
                            .setRandomizedEncryptionRequired(false)
                            .setCertificateSubject(new X500Principal("CN=TV Home Remote"))
                            .setCertificateSerialNumber(new java.math.BigInteger(63, RANDOM).add(java.math.BigInteger.ONE))
                            .setCertificateNotBefore(new Date(System.currentTimeMillis() - 86400000L))
                            .setCertificateNotAfter(new Date(System.currentTimeMillis() + 390L * 86400000L)).build());
                    gen.generateKeyPair();
                }
                PrivateKey key = (PrivateKey) keys.getKey(ALIAS, null);
                java.security.cert.Certificate[] chain = keys.getCertificateChain(ALIAS);
                StringBuilder fp = new StringBuilder();
                for (byte b : MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded()))
                    fp.append(String.format(Locale.ROOT, "%02X", b));
                fingerprint = fp.toString();
                X509ExtendedKeyManager manager = new X509ExtendedKeyManager() {
                    public String[] getClientAliases(String t, java.security.Principal[] i) { return null; }
                    public String chooseClientAlias(String[] t, java.security.Principal[] i, Socket s) { return null; }
                    public String[] getServerAliases(String t, java.security.Principal[] i) { return "RSA".equals(t) ? new String[]{ALIAS} : null; }
                    public String chooseServerAlias(String t, java.security.Principal[] i, Socket s) { return "RSA".equals(t) ? ALIAS : null; }
                    public String chooseEngineServerAlias(String t, java.security.Principal[] i, SSLEngine e) { return "RSA".equals(t) ? ALIAS : null; }
                    public java.security.cert.X509Certificate[] getCertificateChain(String a) {
                        return Arrays.copyOf(chain, chain.length, java.security.cert.X509Certificate[].class);
                    }
                    public PrivateKey getPrivateKey(String a) { return key; }
                };
                SSLContext ssl = SSLContext.getInstance("TLSv1.2");
                ssl.init(new KeyManager[]{manager}, null, RANDOM);
                Exception bindError = null;
                int saved = c.getSharedPreferences("phone_remote", 0).getInt("port", 0);   // keep the same address so the phone stays paired
                int[] order = new int[PORTS.length + 1]; int oi = 0;
                if (saved != 0) order[oi++] = saved;
                for (int pc : PORTS) if (pc != saved) order[oi++] = pc;
                for (int candidate : Arrays.copyOf(order, oi)) {
                    SSLServerSocket attempt = null;
                    try {
                        attempt = (SSLServerSocket) ssl.getServerSocketFactory().createServerSocket();
                        attempt.setReuseAddress(true);
                        attempt.bind(new java.net.InetSocketAddress(candidate), 8);
                        created = attempt; PORT = candidate; bindError = null;
                        c.getSharedPreferences("phone_remote", 0).edit().putInt("port", candidate).apply(); break;
                    } catch (java.io.IOException e) {
                        bindError = e;
                        if (attempt != null) try { attempt.close(); } catch (IOException ignored) { }
                    }
                }
                if (created == null) throw bindError != null ? bindError : new IOException("No free port");
                created.setEnabledProtocols(new String[]{"TLSv1.2"});
                synchronized (PhoneRemote.class) {
                    if (!enabled(c)) { created.close(); return; }
                    server = created;
                    workers = new ThreadPoolExecutor(6, 8, 30, TimeUnit.SECONDS,
                            new ArrayBlockingQueue<>(4));
                    status = "HTTPS ready";
                }
                SSLServerSocket listener = created;
                while (!listener.isClosed()) {
                    Socket client = listener.accept();
                    try { workers.execute(() -> handle(c, client)); }
                    catch (RejectedExecutionException e) { client.close(); }
                }
            } catch (Exception e) {
                lastTlsError = e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage());
                if (lastTlsError.length() > 160) lastTlsError = lastTlsError.substring(0, 160);
                if (enabled(c)) status = "HTTPS unavailable. No insecure fallback.";
            } finally {
                synchronized (PhoneRemote.class) {
                    if (server == created) server = null;
                    starting = false;
                }
                if (created != null) try { created.close(); } catch (IOException ignored) { }
            }
        }, "TVHome-HTTPS-remote").start();
    }

    static synchronized void stop() {
        sessions.clear(); lastCommand.clear(); admins.clear(); save(); pin = ""; pairUntil = 0;
        if (server != null) try { server.close(); } catch (IOException ignored) { }
        if (workers != null) workers.shutdownNow();
        status = "Off";
    }

    static void settings(Activity c) {
        new android.app.AlertDialog.Builder(c, R.style.TvHomeDialog).setTitle("Phone remote · " + status
                + (lastTlsError.isEmpty() ? "" : "\nLast TLS error: " + lastTlsError))
                .setItems(new String[]{"Remote: " + (enabled(c) ? "On" : "Off"), "Pair a phone (remote only)",
                        "Pair a phone as admin (upload, wallpapers, settings)", "Revoke all paired phones"}, (d, which) -> {
                    if (which == 0) {
                        boolean on = !enabled(c);
                        c.getSharedPreferences("phone_remote", 0).edit().putBoolean("enabled", on).apply();
                        if (on) ensure(c.getApplicationContext()); else stop();
                    } else if (which == 1) pairScreen(c, 0, false);
                    else if (which == 2) pairScreen(c, 0, true);
                    else { sessions.clear(); lastCommand.clear(); admins.clear(); save(); android.widget.Toast.makeText(c, "All phones revoked", 0).show(); }
                }).setNegativeButton("Close", null).show();
    }

    private static void pairScreen(Activity c, int tries, boolean admin) {
        if (server == null || server.isClosed()) {
            if (tries == 0) {
                c.getSharedPreferences("phone_remote", 0).edit().putBoolean("enabled", true).apply();
                ensure(c.getApplicationContext());
                android.widget.Toast.makeText(c, "Starting phone remote…", 0).show();
            }
            if (tries < 8) {
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> pairScreen(c, tries + 1, admin), 800);
            } else {
                new android.app.AlertDialog.Builder(c, R.style.TvHomeDialog).setTitle("Phone remote could not start")
                        .setMessage(status + (lastTlsError.isEmpty() ? "" : "\n" + lastTlsError))
                        .setPositiveButton("OK", null).show();
            }
            return;
        }
        synchronized (PhoneRemote.class) {
            pin = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1000000));
            pairUntil = android.os.SystemClock.elapsedRealtime() + 120000;
            attempts = 0;
            pairAdmin = admin;
        }
        String address = address();
        android.widget.LinearLayout box = new android.widget.LinearLayout(c);
        box.setOrientation(1); box.setPadding(24, 8, 24, 8);
        float dens = c.getResources().getDisplayMetrics().density;
        box.setPadding((int) (12 * dens), (int) (4 * dens), (int) (12 * dens), 0);
        android.widget.TextView code = new android.widget.TextView(c);
        code.setText(pin.substring(0, 3) + " " + pin.substring(3));
        code.setTextSize(34); code.setTextColor(0xFFFFFFFF); code.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        code.setLetterSpacing(0.12f);
        box.addView(code);
        android.widget.TextView text = new android.widget.TextView(c);
        text.setTextColor(0xCCF4F4F6); text.setTextSize(13);
        text.setText((admin ? "ADMIN pairing: this phone may upload media and change wallpapers and settings for 2 hours.\n\n" : "")
                + "Pairing code, valid for 2 minutes\n\n" + address + "\n\nCertificate SHA-256\n" + fingerprint
                + "\n\nThe phone's browser will warn about a private certificate. Compare this fingerprint, then continue. "
                + "Home network only; never forward port " + PORT + ". Phones expire after 24 hours or a launcher restart.");
        box.addView(text);
        try {
            io.nayuki.qrcodegen.QrCode qr = io.nayuki.qrcodegen.QrCode.encodeText(address, io.nayuki.qrcodegen.QrCode.Ecc.MEDIUM);
            int size = qr.size + 8, scale = 6;
            android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(size * scale, size * scale, android.graphics.Bitmap.Config.ARGB_8888);
            for (int y = 0; y < size * scale; y++) for (int x = 0; x < size * scale; x++) bitmap.setPixel(x, y,
                    qr.getModule(x / scale - 4, y / scale - 4) ? 0xFF000000 : 0xFFFFFFFF);
            android.widget.ImageView image = new android.widget.ImageView(c);
            image.setImageBitmap(bitmap);
            android.widget.LinearLayout.LayoutParams ilp = new android.widget.LinearLayout.LayoutParams((int) (170 * dens), (int) (170 * dens));
            ilp.topMargin = (int) (10 * dens); box.addView(image, ilp);
        } catch (RuntimeException ignored) { }
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(c, R.style.TvHomeDialog).setTitle("Pair phone")
                .setView(box).setPositiveButton("Done", null).create();
        dialog.setOnDismissListener(d -> { synchronized (PhoneRemote.class) { pin = ""; pairUntil = 0; } });
        dialog.show();
    }

    private static String address() {
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback()) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses()))
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return "https://" + a.getHostAddress() + ":" + PORT;
            }
        } catch (Exception ignored) { }
        return "No local IPv4 address available";
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(); int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') return new String(bytes.toByteArray(), StandardCharsets.US_ASCII).trim();
            if (bytes.size() >= 1024) throw new IOException("Header too long");
            bytes.write(b);
        }
        throw new EOFException();
    }

    // ------------------------------------------------------------------ request handling

    private static void handle(Context c, Socket socket) {
        boolean ready = false;
        try (Socket s = socket) {
            if (!enabled(c)) return;
            InetAddress peer = s.getInetAddress();
            if (!peer.isSiteLocalAddress() && !peer.isLinkLocalAddress() && !peer.isLoopbackAddress()) return;
            InputStream in = new BufferedInputStream(s.getInputStream(), 8192);
            OutputStream out = s.getOutputStream();
            for (int served = 0; served < 600 && enabled(c); served++) {
                s.setSoTimeout(served == 0 ? 4000 : 12000);
                String first = line(in);
                ready = true;
                if (!serve(c, s, in, out, first)) break;
            }
        } catch (javax.net.ssl.SSLException e) {
            if (!ready) {
                lastTlsError = e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage()).replaceAll("[\\r\\n]+", " ");
                if (lastTlsError.length() > 160) lastTlsError = lastTlsError.substring(0, 160);
            }
        } catch (Exception ignored) { }
    }

    /** Serves one request. Returns true when the connection may be reused. */
    private static boolean serve(Context c, Socket s, InputStream in, OutputStream out, String first) throws Exception {
        String[] request = first.split(" ");
        if (request.length != 3) return false;
        Map<String, String> headers = new HashMap<>();
        for (int i = 0; ; i++) {
            String l = line(in); if (l.isEmpty()) break;
            if (i >= 24 || !l.contains(":")) return false;
            String name = l.substring(0, l.indexOf(':')).toLowerCase(Locale.ROOT);
            if (headers.put(name, l.substring(l.indexOf(':') + 1).trim()) != null) return false;
        }
        String host = s.getLocalAddress().getHostAddress() + ":" + PORT;
        if (!host.equals(headers.get("host")) || headers.containsKey("transfer-encoding")) { reply(out, 403, "{}"); return false; }
        boolean keep = !"close".equalsIgnoreCase(headers.getOrDefault("connection", ""));
        String path = request[1];
        if ("GET".equals(request[0]) && "/".equals(path)) {
            try (InputStream html = c.getAssets().open("phone-remote.html")) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream(); byte[] b = new byte[4096]; int n;
                while ((n = html.read(b)) != -1) bytes.write(b, 0, n);
                String ver = "";
                try { ver = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (Exception ignored) { }
                reply(out, 200, new String(bytes.toByteArray(), StandardCharsets.UTF_8).replace("__VERSION__", ver), "text/html; charset=utf-8", keep);
            }
            return keep;
        }
        if (!"POST".equals(request[0]) || !("https://" + host).equals(headers.get("origin"))) { reply(out, 403, "{}"); return false; }
        if (path.startsWith("/upload")) return upload(c, s, in, out, headers, path);
        if (!"application/json".equals(headers.get("content-type"))) { reply(out, 403, "{}"); return false; }
        int length = Integer.parseInt(headers.getOrDefault("content-length", "0"));
        if (length < 2 || length > 4096) { reply(out, 413, "{}"); return false; }
        byte[] body = new byte[length]; int offset = 0;
        while (offset < length) { int n = in.read(body, offset, length - offset); if (n < 0) return false; offset += n; }
        JSONObject json = new JSONObject(new String(body, StandardCharsets.UTF_8));
        if ("/pair".equals(path)) {
            synchronized (PhoneRemote.class) {
                long now = android.os.SystemClock.elapsedRealtime();
                if (!enabled(c) || server == null) { reply(out, 403, "{}"); return false; }
                if (now > pairUntil || now < lockedUntil || pin.isEmpty() || attempts++ >= 5) {
                    lockedUntil = now + 60000; reply(out, 429, "{\"error\":\"Open Pair on the TV and try later\"}"); return false;
                }
                if (!MessageDigest.isEqual(pin.getBytes(StandardCharsets.UTF_8), json.optString("pin").getBytes(StandardCharsets.UTF_8))) {
                    reply(out, 403, "{\"error\":\"Incorrect pairing code\"}"); return false;
                }
                byte[] tokenBytes = new byte[32]; RANDOM.nextBytes(tokenBytes);
                String token = android.util.Base64.encodeToString(tokenBytes, android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE);
                while (sessions.size() >= 12) {      // drop the session closest to expiry, not everyone
                    String oldest = null; long soonest = Long.MAX_VALUE;
                    for (Map.Entry<String, Long> e : sessions.entrySet())
                        if (e.getValue() < soonest) { soonest = e.getValue(); oldest = e.getKey(); }
                    if (oldest == null) break;
                    sessions.remove(oldest); lastCommand.remove(oldest); admins.remove(oldest);
                }
                boolean admin = pairAdmin;
                sessions.put(hash(token), System.currentTimeMillis() + (admin ? ADMIN_TTL : REMOTE_TTL));
                if (admin) admins.add(hash(token));
                save();
                pin = ""; pairUntil = 0; pairAdmin = false;
                reply(out, 200, new JSONObject().put("token", token).put("admin", admin).toString(), keep); return keep;
            }
        }
        String token = bearer(headers);
        if (!valid(token)) { sessions.remove(hash(token)); admins.remove(hash(token)); reply(out, 401, "{\"error\":\"Pair again on the TV\"}"); return false; }
        boolean admin = admins.contains(hash(token));

        switch (path) {
            case "/apps": {
                org.json.JSONArray apps = new org.json.JSONArray();
                android.content.pm.PackageManager pm = c.getPackageManager();
                Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
                for (android.content.pm.ResolveInfo info : pm.queryIntentActivities(query, 0)) {
                    if (apps.length() >= 200) break;
                    apps.put(new JSONObject().put("package", info.activityInfo.packageName).put("name", info.loadLabel(pm).toString()));
                }
                reply(out, 200, new JSONObject().put("apps", apps).toString(), keep); return keep;
            }
            case "/icon": {
                String pkg = json.optString("package");
                if (!pkg.matches(PKG)) { reply(out, 400, "{\"error\":\"Bad package\"}"); return false; }
                String png = iconPng(c, pkg);
                if (png == null) { reply(out, 404, "{\"error\":\"No icon\"}", keep); return keep; }
                reply(out, 200, new JSONObject().put("png", png).toString(), keep); return keep;
            }
            case "/state": {
                Object[] st = PowerService.inputState();
                JSONObject o = new JSONObject().put("editable", st[0]).put("password", st[1]).put("text", st[2])
                        .put("a11y", PowerService.instance != null).put("gestures", PowerService.canGesture()).put("adb", adbWorks(c)).put("adbError", adbError).put("sharing", ShareOverlay.isShowing());
                reply(out, 200, o.toString(), keep); return keep;
            }
            case "/pointer": {
                final String act = json.optString("act", "move");
                final float dx = (float) Math.max(-400, Math.min(400, json.optDouble("dx", 0)));
                final float dy = (float) Math.max(-400, Math.min(400, json.optDouble("dy", 0)));
                if ("move".equals(act)) {
                    UI.post(() -> RemoteCursor.move(dx, dy));
                    reply(out, 200, "{}", keep); return keep;
                }
                if ("tap".equals(act)) {
                    float[] xy = RemoteCursor.position();
                    if (PowerService.clickAt(xy[0], xy[1], false) || adbKeys(c, new int[]{23})) { reply(out, 200, "{}", keep); return keep; }
                }
                final String[] result = {null};
                CountDownLatch latch = new CountDownLatch(1);
                UI.post(() -> { try {
                    if ("tap".equals(act)) result[0] = RemoteCursor.tap(false);
                    else if ("long".equals(act)) result[0] = RemoteCursor.tap(true);
                    else if ("scroll".equals(act)) result[0] = RemoteCursor.scroll(dx, dy);
                    else if ("hide".equals(act)) RemoteCursor.hide();
                    else result[0] = "Unknown pointer action";
                } finally { latch.countDown(); } });
                if (!latch.await(1, TimeUnit.SECONDS)) { reply(out, 503, "{\"error\":\"TV busy\"}", keep); return keep; }
                reply(out, result[0] == null ? 200 : 409, result[0] == null ? "{}" : new JSONObject().put("error", result[0]).toString(), keep);
                return keep;
            }
            case "/settings":
            case "/library": {
                if (!admin) { reply(out, 403, "{\"error\":\"Pair as admin on the TV to use this\"}", keep); return keep; }
                final JSONObject[] result = {null};
                final String[] error = {null};
                CountDownLatch latch = new CountDownLatch(1);
                final boolean lib = "/library".equals(path);
                UI.post(() -> { try { result[0] = lib ? libraryOp(c, json) : settingsOp(c, json); }
                    catch (IllegalArgumentException e) { error[0] = e.getMessage(); }
                    catch (Exception e) { error[0] = "Could not apply on the TV"; }
                    finally { latch.countDown(); } });
                if (!latch.await(4, TimeUnit.SECONDS)) { reply(out, 503, "{\"error\":\"TV busy\"}", keep); return keep; }
                if (error[0] != null) { reply(out, 409, new JSONObject().put("error", error[0]).toString(), keep); return keep; }
                reply(out, 200, result[0].toString(), keep); return keep;
            }
            case "/layout": {
                if (!admin) { reply(out, 403, "{\"error\":\"Pair as admin on the TV to design Home\"}", keep); return keep; }
                final JSONObject[] result = {null};
                final String[] error = {null};
                CountDownLatch latch = new CountDownLatch(1);
                UI.post(() -> { try { result[0] = layoutOp(c, json); }
                    catch (IllegalArgumentException e) { error[0] = e.getMessage(); }
                    catch (Exception e) { error[0] = "Could not apply on the TV"; }
                    finally { latch.countDown(); } });
                if (!latch.await(5, TimeUnit.SECONDS)) { reply(out, 503, "{\"error\":\"TV busy\"}", keep); return keep; }
                if (error[0] != null) { reply(out, 409, new JSONObject().put("error", error[0]).toString(), keep); return keep; }
                reply(out, 200, result[0].toString(), keep); return keep;
            }
            case "/find": {
                try {
                    reply(out, 200, PhoneFinder.find(c, hash(token), json.optString("q")).toString(), keep);
                } catch (IllegalArgumentException e) {
                    reply(out, 409, new JSONObject().put("error", e.getMessage()).toString(), keep);
                } catch (Exception e) {
                    reply(out, 502, "{\"error\":\"Search unavailable, check the TV's internet\"}", keep);
                }
                return keep;
            }
            case "/play": {
                if (KidsMode.active(c)) { reply(out, 403, "{\"error\":\"Kids mode is on\"}", keep); return keep; }
                try {
                    String note = PhoneFinder.play(c, hash(token), json.optInt("title", -1), json.optInt("offer", -1));
                    reply(out, 200, new JSONObject().put("note", note).toString(), keep);
                } catch (IllegalArgumentException e) {
                    reply(out, 409, new JSONObject().put("error", e.getMessage()).toString(), keep);
                }
                return keep;
            }
            case "/ask": {
                if (json.has("config")) {
                    if (!admin) { reply(out, 403, "{\"error\":\"Pair as admin on the TV to set up the assistant\"}", keep); return keep; }
                    try { reply(out, 200, Assistant.configure(c, json.getJSONObject("config")).toString(), keep); }
                    catch (IllegalArgumentException e) { reply(out, 409, new JSONObject().put("error", e.getMessage()).toString(), keep); }
                    return keep;
                }
                try {
                    reply(out, 200, Assistant.ask(c, hash(token), json.optString("text")).toString(), keep);
                } catch (IllegalArgumentException e) {
                    reply(out, 409, new JSONObject().put("error", e.getMessage()).toString(), keep);
                } catch (Exception e) {
                    reply(out, 502, new JSONObject().put("error", "Assistant failed: " + e.getMessage()).toString(), keep);
                }
                return keep;
            }
            case "/kids": {
                if (!admin) { reply(out, 403, "{\"error\":\"Pair as admin on the TV to set up kids mode\"}", keep); return keep; }
                try {
                    reply(out, 200, KidsMode.op(c, json).toString(), keep);
                } catch (IllegalArgumentException e) {
                    reply(out, 409, new JSONObject().put("error", e.getMessage()).toString(), keep);
                }
                return keep;
            }
            case "/home": {
                if (!admin && !json.optString("op").equals("state")) { reply(out, 403, "{\"error\":\"Pair as admin on the TV to change smart home\"}", keep); return keep; }
                try {
                    reply(out, 200, HomeAssistant.op(c, json).toString(), keep);
                } catch (IllegalArgumentException e) {
                    reply(out, 409, new JSONObject().put("error", e.getMessage()).toString(), keep);
                } catch (Exception e) {
                    reply(out, 502, "{\"error\":\"Home Assistant did not answer\"}", keep);
                }
                return keep;
            }
            case "/command":
                break;
            default:
                reply(out, 404, "{}"); return false;
        }

        final String cmd0 = json.optString("command");
        if ("edit".equals(cmd0)) {
            String err = editText(c, json.optString("full"), json.optString("add"), json.optInt("del", 0));
            reply(out, err == null ? 200 : 409, err == null ? "{}" : new JSONObject().put("error", err).toString(), keep); return keep;
        }
        if ("enter".equals(cmd0)) {
            String err = PowerService.imeEnter();
            if (err != null) err = adbKeys(c, new int[]{66}) ? null : err;
            reply(out, err == null ? 200 : 409, err == null ? "{}" : new JSONObject().put("error", err).toString(), keep); return keep;
        }
        if (System.currentTimeMillis() >= adbDownUntil && ("keys".equals(cmd0) || KEYS.containsKey(cmd0))) {
            int[] codes;
            if ("keys".equals(cmd0)) {
                String[] parts = json.optString("text").split(",");
                java.util.ArrayList<Integer> list = new java.util.ArrayList<>();
                for (String part : parts) { Integer k = KEYS.get(part.trim()); if (k != null && list.size() < 8) list.add(k); }
                codes = new int[list.size()]; for (int i = 0; i < codes.length; i++) codes[i] = list.get(i);
            } else codes = new int[]{KEYS.get(cmd0)};
            for (int k : codes) if (!KEYQ.offer(k)) break;
            startKeys(c);
            reply(out, 200, "{}", keep); return keep;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        Long last = lastCommand.put(hash(token), now);
        final String command = json.optString("command");
        if (last != null && now - last < 100 && !"text".equals(command) && !"keys".equals(command)) { reply(out, 429, "{\"error\":\"Please slow down\"}", keep); return keep; }
        final String app = json.optString("package");
        final String extra = json.optString("text", json.optString("url"));
        final String[] result = {"TV Home must be visible"};
        CountDownLatch latch = new CountDownLatch(1);
        UI.post(() -> { try {
            if (enabled(c) && valid(token)) result[0] = command(c, command, app, extra);
            else result[0] = "Remote disabled or phone revoked";
        } finally { latch.countDown(); } });
        if (!latch.await(2, TimeUnit.SECONDS)) { reply(out, 503, "{\"error\":\"TV busy\"}", keep); return keep; }
        reply(out, result[0] == null ? 200 : 409, result[0] == null ? "{}" : new JSONObject().put("error", result[0]).toString(), keep);
        return keep;
    }

    private static final String PKG = "[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+";

    private static String bearer(Map<String, String> headers) {
        String auth = headers.getOrDefault("authorization", "");
        return auth.startsWith("Bearer ") ? auth.substring(7) : "";
    }

    private static boolean valid(String token) {
        if (appCtx != null) load(appCtx);
        Long expiry = sessions.get(hash(token));
        return expiry != null && expiry >= System.currentTimeMillis();
    }

    // ------------------------------------------------------------------ uploads (admin only)

    private static final long CAP_PHOTO = 40L << 20, CAP_VIDEO = 1536L << 20;
    private static final String PHOTO_EXT = "jpg|jpeg|png|webp|gif", VIDEO_EXT = "mp4|m4v|webm|mkv|mov|3gp|3gpp";

    private static boolean upload(Context c, Socket s, InputStream in, OutputStream out, Map<String, String> headers, String target) throws Exception {
        String token = bearer(headers);
        if (!valid(token)) { reply(out, 401, "{\"error\":\"Pair again on the TV\"}"); return false; }
        if (!admins.contains(hash(token))) { reply(out, 403, "{\"error\":\"Pair as admin on the TV to upload\"}"); return false; }
        if (!"application/octet-stream".equals(headers.get("content-type"))) { reply(out, 415, "{}"); return false; }
        Map<String, String> q = new HashMap<>();
        int qi = target.indexOf('?');
        if (qi >= 0) for (String kv : target.substring(qi + 1).split("&")) {
            int e = kv.indexOf('='); if (e < 1) continue;
            q.put(kv.substring(0, e), URLDecoder.decode(kv.substring(e + 1), "UTF-8"));
        }
        String kind = q.getOrDefault("kind", ""), name = q.getOrDefault("name", "upload").replaceAll("[^A-Za-z0-9._ -]", "_");
        if (name.length() > 90) name = name.substring(name.length() - 90);
        String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
        boolean photo = ext.matches(PHOTO_EXT), videoFile = ext.matches(VIDEO_EXT);
        if (!(photo || videoFile) || !Arrays.asList("library", "wallpaper", "show").contains(kind)
                || ("wallpaper".equals(kind) && !photo)) {
            reply(out, 415, "{\"error\":\"Unsupported file type for this action\"}"); return false;
        }
        long length;
        try { length = Long.parseLong(headers.getOrDefault("content-length", "0")); } catch (NumberFormatException e) { length = 0; }
        long cap = photo ? CAP_PHOTO : CAP_VIDEO;
        if (length < 1 || length > cap) { reply(out, 413, "{\"error\":\"File too large (max " + (cap >> 20) + " MB)\"}"); return false; }
        File dir = new File(c.getCacheDir(), "uploads"); dir.mkdirs();
        if (dir.getUsableSpace() < length + (64L << 20)) { reply(out, 507, "{\"error\":\"Not enough free space on the TV\"}"); return false; }
        File tmp = File.createTempFile("upload", "." + ext, dir);
        boolean done = false;
        try {
            s.setSoTimeout(30000);
            try (OutputStream file = new FileOutputStream(tmp)) {
                byte[] buf = new byte[64 * 1024]; long left = length;
                while (left > 0) {
                    int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n < 0) throw new EOFException();
                    file.write(buf, 0, n); left -= n;
                }
            }
            String message;
            if ("library".equals(kind)) {
                com.pandxsah.tvhome.present.Presenter.addMedia(c, tmp, name, null);   // moves the file
                message = "Added to the library (used by the screensaver)";
            } else if ("wallpaper".equals(kind)) {
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inJustDecodeBounds = true; android.graphics.BitmapFactory.decodeFile(tmp.getAbsolutePath(), o);
                int sample = 1; while (o.outWidth / sample > 3840 || o.outHeight / sample > 2160) sample *= 2;
                o.inJustDecodeBounds = false; o.inSampleSize = sample;
                android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeFile(tmp.getAbsolutePath(), o);
                if (bmp == null) { reply(out, 415, "{\"error\":\"Could not read this image\"}"); return false; }
                int slot = CustomMedia.addCustomWallpaperSlot(c, CustomMedia.SCOPE_SCENE, bmp);
                message = "Added as custom wallpaper " + slot;
            } else {
                File shared = new File(c.getCacheDir(), "shared"); shared.mkdirs();
                File[] old = shared.listFiles(); if (old != null) for (File f : old) f.delete();
                final File dest = new File(shared, "current." + ext);
                if (!tmp.renameTo(dest)) throw new IOException("move failed");
                final String[] err = {null};
                CountDownLatch latch = new CountDownLatch(1);
                UI.post(() -> { try { err[0] = ShareOverlay.show(dest, null); } finally { latch.countDown(); } });
                latch.await(3, TimeUnit.SECONDS);
                if (err[0] != null) { reply(out, 409, new JSONObject().put("error", err[0]).toString()); done = true; return false; }
                message = "Showing on the TV";
            }
            done = true;
            reply(out, 200, new JSONObject().put("message", message).toString(), true);
            return true;
        } catch (Exception e) {
            if (!done) try { reply(out, 500, "{\"error\":\"Upload failed\"}"); } catch (Exception ignored) { }
            return false;
        } finally {
            if (tmp.exists()) tmp.delete();
        }
    }

    // ------------------------------------------------------------------ settings and library (admin, UI thread)

    /** Home designer: get the layout and the widgets that can be placed, save a new layout, reset, or switch canvas Home on or off. */
    private static JSONObject layoutOp(Context c, JSONObject j) throws Exception {
        MainActivity home = MainActivity.activeInstance;
        if (home == null) throw new IllegalArgumentException("Open Home on the TV first");
        String op = j.optString("op", "get");
        if ("set".equals(op)) {
            String err = CanvasHome.save(c, j.getJSONArray("items"));
            if (err != null) throw new IllegalArgumentException(err);
            CanvasHome.setEnabled(c, true);
            home.refreshClassicDashboard();
        } else if ("reset".equals(op)) {
            CanvasHome.reset(c);
            home.refreshClassicDashboard();
        } else if ("enable".equals(op)) {
            CanvasHome.setEnabled(c, j.optBoolean("on"));
            home.refreshClassicDashboard();
        }
        return new JSONObject().put("on", CanvasHome.enabled(c))
                .put("items", CanvasHome.layout(home))
                .put("available", CanvasHome.availableJson(home))
                .put("cols", CanvasHome.COLS).put("rows", CanvasHome.ROWS);
    }

    private static JSONObject settingsOp(Context c, JSONObject j) throws Exception {
        String op = j.optString("op", "get"), scope = CustomMedia.SCOPE_SCENE;
        if ("set".equals(op)) {
            String key = j.optString("key"), value = j.optString("value");
            switch (key) {
                case "stay":
                    if (!Scenes.setStaySeconds(c, Integer.parseInt(value))) throw new IllegalArgumentException("Unsupported time");
                    break;
                case "reddit_interval": {
                    int v = Integer.parseInt(value); boolean ok = false;
                    for (int o : CustomMedia.REDDIT_INTERVAL_MINS) ok |= o == v;
                    if (!ok) throw new IllegalArgumentException("Unsupported interval");
                    CustomMedia.setRedditIntervalMinutes(c, scope, v);
                    break;
                }
                case "toggle_sub": {
                    boolean known = false;
                    for (String sub : CustomMedia.getAllKnownRedditSubreddits(c, scope)) known |= sub.equals(value);
                    if (!known) throw new IllegalArgumentException("Unknown source");
                    CustomMedia.toggleRedditSubreddit(c, scope, value);
                    CustomMedia.fetchNextRedditWallpaperAsync(c, scope, null);
                    break;
                }
                case "add_sub":
                    if (value.length() < 2 || value.length() > 40) throw new IllegalArgumentException("Enter a subreddit name");
                    CustomMedia.addCustomRedditSubreddit(c, scope, value);
                    CustomMedia.fetchNextRedditWallpaperAsync(c, scope, null);
                    break;
                case "dim": {
                    int v = Integer.parseInt(value);
                    if (v < Dimmer.OFF || v > Dimmer.AUTO) throw new IllegalArgumentException("Unsupported level");
                    if (!Dimmer.setLevel(c, v)) throw new IllegalArgumentException("Turn on the TV Home accessibility service first");
                    break;
                }
                case "next_wall":
                    CustomMedia.fetchNextRedditWallpaperAsync(c, scope, null);
                    break;
                default:
                    throw new IllegalArgumentException("Unknown setting");
            }
        }
        JSONObject o = new JSONObject();
        o.put("stay", Scenes.getStaySeconds(c));
        org.json.JSONArray stays = new org.json.JSONArray(); for (int v : Scenes.STAY_OPTIONS) stays.put(v);
        o.put("stayOptions", stays);
        o.put("dim", Dimmer.level(c));
        org.json.JSONArray dims = new org.json.JSONArray();
        for (int v = Dimmer.OFF; v <= Dimmer.AUTO; v++) dims.put(new JSONObject().put("id", v).put("label", Dimmer.label(v)));
        o.put("dimOptions", dims);
        o.put("redditMins", CustomMedia.getRedditIntervalMinutes(c, scope));
        org.json.JSONArray mins = new org.json.JSONArray(); for (int v : CustomMedia.REDDIT_INTERVAL_MINS) mins.put(v);
        o.put("redditOptions", mins);
        Set<String> on = CustomMedia.getRedditSubreddits(c, scope);
        org.json.JSONArray subs = new org.json.JSONArray();
        for (String sub : CustomMedia.getAllKnownRedditSubreddits(c, scope))
            subs.put(new JSONObject().put("id", sub).put("label", CustomMedia.sourceLabel(sub)).put("on", on.contains(sub)));
        o.put("subs", subs);
        return o;
    }

    private static JSONObject libraryOp(Context c, JSONObject j) throws Exception {
        if ("delete".equals(j.optString("op"))) {
            if (!com.pandxsah.tvhome.present.Presenter.deleteMedia(c, j.optString("id"))) throw new IllegalArgumentException("Not found");
        }
        org.json.JSONArray items = new org.json.JSONArray();
        for (String[] m : com.pandxsah.tvhome.present.Presenter.mediaList(c))
            items.put(new JSONObject().put("id", m[0]).put("name", m[1]).put("kind", m[2]).put("size", Long.parseLong(m[3])));
        return new JSONObject().put("items", items);
    }

    // ------------------------------------------------------------------ icons and commands

    private static final Map<String, String> ICONS = new java.util.concurrent.ConcurrentHashMap<>();

    /** App icon from the TV as base64 PNG (128px), only for apps that have a TV launcher entry. */
    private static String iconPng(Context c, String pkg) {
        String cached = ICONS.get(pkg);
        if (cached != null) return cached;
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER).setPackage(pkg);
            android.content.pm.ResolveInfo ri = pm.resolveActivity(q, 0);
            if (ri == null) return null;
            android.graphics.drawable.Drawable d = ri.loadIcon(pm);
            if (d == null) return null;
            android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(128, 128, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas cv = new android.graphics.Canvas(b);
            d.setBounds(0, 0, 128, 128); d.draw(cv);
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, png); b.recycle();
            String out = android.util.Base64.encodeToString(png.toByteArray(), android.util.Base64.NO_WRAP);
            if (ICONS.size() < 300) ICONS.put(pkg, out);
            return out;
        } catch (Exception e) { return null; }
    }

    // ------------------------------------------------------------------ system-wide keys and typing through local ADB

    private static final Map<String, Integer> KEYS = new HashMap<>();
    static { KEYS.put("up", 19); KEYS.put("down", 20); KEYS.put("left", 21); KEYS.put("right", 22); KEYS.put("ok", 23); KEYS.put("back", 4); KEYS.put("playpause", 85); }
    private static final java.util.concurrent.LinkedBlockingQueue<Integer> KEYQ = new java.util.concurrent.LinkedBlockingQueue<>(32);
    private static volatile long adbDownUntil;
    private static volatile String adbError = "";
    private static volatile long adbProbeAt;
    private static volatile boolean adbOk;

    /** Real check (runs a command through local ADB), cached for 8 seconds. Call from a worker thread. */
    private static boolean adbWorks(Context c) {
        long now = System.currentTimeMillis();
        if (now - adbProbeAt < 8000) return adbOk;
        adbProbeAt = now;
        try { LocalAdb.execShellOutput(c, "echo ok"); adbOk = true; adbError = ""; }
        catch (Exception e) { adbOk = false; adbError = "PORT_CLOSED".equals(e.getMessage()) ? "ADB port 5555 is closed" : String.valueOf(e.getMessage()); }
        if (adbOk) adbDownUntil = 0;
        return adbOk;
    }
    private static Thread keyThread;

    private static synchronized void startKeys(Context c) {
        if (keyThread != null && keyThread.isAlive()) return;
        final Context app = c.getApplicationContext();
        keyThread = new Thread(() -> {
            while (true) {
                try {
                    Integer first = KEYQ.poll(60, TimeUnit.SECONDS);
                    if (first == null) { synchronized (PhoneRemote.class) { keyThread = null; } return; }
                    java.util.ArrayList<Integer> batch = new java.util.ArrayList<>(); batch.add(first);
                    Integer k; while (batch.size() < 8 && (k = KEYQ.poll()) != null) batch.add(k);
                    int[] codes = new int[batch.size()]; for (int i = 0; i < codes.length; i++) codes[i] = batch.get(i);
                    if (!adbKeys(app, codes)) {
                        adbDownUntil = System.currentTimeMillis() + 30000;   // fall back to in-app keys for a while
                        UI.post(() -> { android.app.Activity t = TvHomeApplication.top; if (t == null) return;
                            for (int code : codes) { t.dispatchKeyEvent(new android.view.KeyEvent(0, code)); t.dispatchKeyEvent(new android.view.KeyEvent(1, code)); } });
                    }
                } catch (InterruptedException e) { return; }
            }
        }, "tvhome-remote-keys");
        keyThread.setDaemon(true); keyThread.start();
    }

    /** Presses real keys system-wide, exactly like a physical remote (needs the TV Home local ADB pairing). */
    private static boolean adbKeys(Context c, int[] codes) {
        StringBuilder sb = new StringBuilder("input keyevent");
        for (int k : codes) sb.append(' ').append(k);
        try { LocalAdb.execShellOutput(c, sb.toString()); return true; } catch (Exception e) { adbError = String.valueOf(e.getMessage()); return false; }
    }

    /** Types into the TV: accessibility set-text first, then real key input through local ADB (works in custom keyboards). */
    private static String editText(Context c, String full, String add, int del) {
        if (full.length() > 500) full = full.substring(0, 500);
        String err = PowerService.setFocusedText(full);
        if (err == null) return null;
        if (del > 60) del = 60;
        java.util.ArrayList<String> cmds = new java.util.ArrayList<>();
        if (del > 0) { StringBuilder sb = new StringBuilder("input keyevent"); for (int i = 0; i < del; i++) sb.append(" 67"); cmds.add(sb.toString()); }
        StringBuilder t = new StringBuilder();
        for (char ch : add.toCharArray()) {
            if (ch == ' ') t.append("%s");
            else if (ch == '\'') t.append("'\\''");
            else if (ch < 127 && ch >= 33 && ch != '%' && ch != '\\' && ch != '`' && ch != '"' && ch != '$') t.append(ch);
        }
        if (t.length() > 0) cmds.add("input text '" + t + "'");
        if (cmds.isEmpty()) return null;
        return LocalAdb.execShellSequential(c, cmds, null) ? null : "Open a search or text field on the TV first (and pair ADB for apps with their own keyboard)";
    }

    private static void mediaKey(Context c) {
        android.media.AudioManager am = (android.media.AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        am.dispatchMediaKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        am.dispatchMediaKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
    }

    /** Runs a remote command on the UI thread and waits up to 2 s (for the assistant). Null means done. */
    static String runCommand(Context c, String command, String app, String extra) {
        final String[] result = {"TV busy"};
        CountDownLatch latch = new CountDownLatch(1);
        UI.post(() -> { try { result[0] = command(c, command, app, extra); } finally { latch.countDown(); } });
        try { if (!latch.await(2, TimeUnit.SECONDS)) return "TV busy"; } catch (InterruptedException e) { return "TV busy"; }
        return result[0];
    }

    private static String command(Context c, String command, String app, String extra) {
        MainActivity activity = MainActivity.activeInstance;
        final android.app.Activity top = TvHomeApplication.top;
        try {
            // Work from anywhere
            if ("home".equals(command)) return PowerService.sendGlobalAction(2) ? null : "Enable TV Home accessibility for Home";
            if ("back".equals(command) && top == null)
                return PowerService.sendGlobalAction(1) ? null : "Enable TV Home accessibility for Back outside the launcher";
            if ("volup".equals(command) || "voldown".equals(command) || "mute".equals(command)) {
                android.media.AudioManager am = (android.media.AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
                if (am == null) return "Volume unavailable on this TV";
                int dir = "volup".equals(command) ? android.media.AudioManager.ADJUST_RAISE
                        : "voldown".equals(command) ? android.media.AudioManager.ADJUST_LOWER
                        : android.media.AudioManager.ADJUST_TOGGLE_MUTE;
                am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, dir, android.media.AudioManager.FLAG_SHOW_UI);
                return null;
            }
            if (Arrays.asList("play", "pause", "playpause", "next", "previous").contains(command)) {
                if (ShareOverlay.isShowing()) {
                    if ("play".equals(command) || "pause".equals(command) || "playpause".equals(command)) { ShareOverlay.toggle(); return null; }
                    ShareOverlay.seek("next".equals(command) ? 10_000 : -10_000); return null;
                }
                android.media.session.MediaController mc = HomeDashboard.activeMusicController(c);
                if ((mc == null || mc.getPlaybackState() == null) && command.equals("playpause")) { mediaKey(c); return null; }
                if (mc == null || mc.getPlaybackState() == null) return "No accessible music session";
                if (command.equals("playpause")) command = mc.getPlaybackState().getState() == android.media.session.PlaybackState.STATE_PLAYING ? "pause" : "play";
                long action = command.equals("play") ? 4 : command.equals("pause") ? 2 : command.equals("next") ? 32 : 16;
                if ((mc.getPlaybackState().getActions() & action) == 0) return "Playback action unavailable";
                if (command.equals("play")) mc.getTransportControls().play();
                else if (command.equals("pause")) mc.getTransportControls().pause();
                else if (command.equals("next")) mc.getTransportControls().skipToNext();
                else mc.getTransportControls().skipToPrevious();
                return null;
            }
            if ("keys".equals(command)) {
                if (top == null) return "Open TV Home on the TV, or pair ADB in TV Home settings to use the D-pad everywhere";
                for (String part : extra.split(",")) {
                    Integer k = KEYS.get(part.trim());
                    if (k == null) continue;
                    top.dispatchKeyEvent(new android.view.KeyEvent(0, k)); top.dispatchKeyEvent(new android.view.KeyEvent(1, k));
                }
                return null;
            }
            if ("share_stop".equals(command)) { ShareOverlay.dismiss(); return null; }
            // Typing (accessibility service)
            if ("text".equals(command)) return PowerService.setFocusedText(extra.length() > 500 ? extra.substring(0, 500) : extra);
            if ("enter".equals(command)) return PowerService.imeEnter();

            if ("playpause".equals(command)) { mediaKey(c); return null; }
            // Everything below needs a TV Home screen in front
            if (top == null && "ok".equals(command)) { mediaKey(c); return null; }   // no ADB: OK acts as play/pause for the active player
            if (top == null) return "Arrows need Wireless debugging paired in TV Home settings (or open TV Home)";
            Map<String, Integer> keys = new HashMap<>();
            keys.put("up", 19); keys.put("down", 20); keys.put("left", 21); keys.put("right", 22); keys.put("ok", 23); keys.put("back", 4);
            if (keys.containsKey(command)) {
                int key = keys.get(command);
                top.dispatchKeyEvent(new android.view.KeyEvent(0, key));
                top.dispatchKeyEvent(new android.view.KeyEvent(1, key)); return null;
            }
            if ("launch".equals(command) && !KidsMode.allowed(c, app)) return "Kids mode is on: that app isn't allowed";
            if ("launch".equals(command) && app.matches(PKG)) {
                Intent intent = c.getPackageManager().getLeanbackLaunchIntentForPackage(app);
                if (intent == null) return "This app has no TV launcher entry";
                top.startActivity(intent); return null;
            }
            if ("controls".equals(command)) {
                if (activity == null || !activity.resumed) return "Go to the TV Home screen first";
                activity.showControlCenter(); return null;
            }
            if ("edit_home".equals(command)) {
                top.startActivity(new Intent(c, MainActivity.class).putExtra("edit_home", true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                return null;
            }
            if ("open_settings".equals(command)) { top.startActivity(new Intent(c, SettingsActivity.class)); return null; }
            if ("open_quick".equals(command)) { top.startActivity(new Intent(c, SettingsActivity.class).putExtra("page", "quick")); return null; }
            return "Unknown command";
        } catch (Exception e) { return "Action unavailable on this TV"; }
    }

    private static void reply(OutputStream out, int code, String text) throws IOException { reply(out, code, text, "application/json", false); }
    private static void reply(OutputStream out, int code, String text, boolean keep) throws IOException { reply(out, code, text, "application/json", keep); }
    private static void reply(OutputStream out, int code, String text, String type, boolean keep) throws IOException {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        out.write(("HTTP/1.1 " + code + " Response\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length
                + "\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer"
                + "\r\nContent-Security-Policy: default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data: https://images.justwatch.com; frame-ancestors 'none'; base-uri 'none'"
                + (keep ? "\r\nConnection: keep-alive\r\nKeep-Alive: timeout=12" : "\r\nConnection: close") + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(body); out.flush();
    }
}
