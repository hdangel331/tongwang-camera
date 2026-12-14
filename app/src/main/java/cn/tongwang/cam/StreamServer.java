package cn.tongwang.cam;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** A single, in-memory sharing session bound to one LAN address. No outbound connections. */
final class StreamServer implements Closeable {
    private static final int MAX_CLIENTS = 8;
    private static final int MAX_VIEWERS = 3;
    private static final long WINDOW = TimeUnit.SECONDS.toNanos(30);
    private static final String BOUNDARY = "tongwangframe";
    private static final String COMMON =
            "Cache-Control: private, no-store, max-age=0\r\n" +
            "X-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\n" +
            "Referrer-Policy: no-referrer\r\nCross-Origin-Resource-Policy: same-origin\r\n" +
            "Content-Security-Policy: default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; img-src 'self' blob: data:; base-uri 'none'; frame-ancestors 'none'; form-action 'self'\r\n" +
            "Connection: close\r\n";
    private final byte[] page;
    private final ServerSocket listener;
    private final Set<Socket> clients = Collections.newSetFromMap(new ConcurrentHashMap<Socket,Boolean>());
    private final ExecutorService workers = Executors.newFixedThreadPool(MAX_CLIENTS);
    private final String host, cookie;
    final String code;
    final Inet4Address address;
    private final int prefix;
    private final Runnable failed;
    private final AtomicInteger viewers = new AtomicInteger();
    private final Object frames = new Object();
    private volatile boolean running = true;
    private final ArrayDeque<Long> failures = new ArrayDeque<>();
    private Frame latest;

    static final class Frame {
        final byte[] jpeg;
        final int degrees;
        Frame(byte[] jpeg, int degrees) { this.jpeg = jpeg; this.degrees = degrees; }
    }

    StreamServer(Inet4Address ip, int prefix, byte[] page, String fixedCode, Runnable failed) throws IOException {
        this.address = ip;
        this.prefix = prefix;
        this.page = page;
        this.failed = failed;
        SecureRandom rng = new SecureRandom();
        if (fixedCode != null && !fixedCode.matches("[0-9]{6}")) throw new IllegalArgumentException();
        code = fixedCode != null ? fixedCode : String.format(Locale.US, "%06d", rng.nextInt(1000000));
        StringBuilder secret = new StringBuilder("tw_session=");
        for (int i=0; i<32; i++) secret.append("0123456789abcdef".charAt(rng.nextInt(16)));
        cookie = secret.toString();
        listener = bind(ip);
        host = ip.getHostAddress() + ":" + listener.getLocalPort();
    }

    private static ServerSocket bind(Inet4Address ip) throws IOException {
        for (int port=8080; port<=8089; port++) {
            ServerSocket s = new ServerSocket();
            try {
                s.setReuseAddress(true);
                s.bind(new InetSocketAddress(ip, port), MAX_CLIENTS);
                return s;
            } catch (IOException e) {
                s.close();
                if (!(e instanceof BindException) || port == 8089) throw e;
            }
        }
        throw new IOException("No available port");
    }

    void start() { new Thread(this::accept, "lan-listener").start(); }
    String url() { return "http://" + host; }
    int count() { return viewers.get(); }

    static boolean sameNetwork(InetAddress a, InetAddress b, int bits) {
        if (!(a instanceof Inet4Address) || !(b instanceof Inet4Address) || bits < 1 || bits > 32) return false;
        byte[] left = a.getAddress(), right = b.getAddress();
        for (int i=0; bits>0; i++, bits-=8) {
            int mask = 0xff << Math.max(0, 8-bits);
            if (((left[i]^right[i]) & mask) != 0) return false;
        }
        return true;
    }

    private void accept() {
        try {
            while (running) {
                Socket s = listener.accept();
                if (!running || clients.size() >= MAX_CLIENTS || !sameNetwork(address, s.getInetAddress(), prefix)) {
                    closeSocket(s);
                    continue;
                }
                clients.add(s);
                try {
                    workers.execute(() -> {
                        try {
                            if (running) serve(s);
                        } catch (IOException | InterruptedException ignored) {
                            // Closing the tab, or stopping sharing, closes the stream socket.
                        } finally {
                            clients.remove(s);
                            closeSocket(s);
                        }
                    });
                } catch (RejectedExecutionException e) {
                    clients.remove(s);
                    closeSocket(s);
                }
            }
        } catch (IOException e) {
            if (running) failed.run();
        }
    }

    private void serve(Socket s) throws IOException, InterruptedException {
        s.setSoTimeout(4000);
        s.setTcpNoDelay(true);
        s.setSendBufferSize(128*1024);
        InputStream in = new BufferedInputStream(s.getInputStream());
        OutputStream out = new BufferedOutputStream(s.getOutputStream());
        byte[] data = new byte[8192];
        int size=0;
        while (true) {
            int c = in.read();
            if (c < 0 || size == data.length) return;
            data[size++] = (byte)c;
            if (size>=4 && c==10 && data[size-2]==13 && data[size-3]==10 && data[size-4]==13) break;
        }
        String[] lines = new String(data,0,size,StandardCharsets.US_ASCII).split("\r\n");
        if (lines.length < 2) return;
        String[] request = lines[0].split(" ");
        if (request.length != 3) return;
        String method = request[0], path = request[1];
        Map<String,String> headers = new HashMap<>();
        for(int i=1; i<lines.length; i++) {
            int split = lines[i].indexOf(':');
            if (split <= 0) return;
            String k = lines[i].substring(0,split).trim().toLowerCase(Locale.US);
            if (headers.put(k, lines[i].substring(split+1).trim()) != null) return;
        }
        String origin = headers.get("origin");
        if (!host.equals(headers.get("host")) || (origin != null && !url().equals(origin))
                || headers.containsKey("transfer-encoding")) {
            status(out,"403 Forbidden");
            return;
        }
        if (method.equals("GET") && path.equals("/")) {
            reply(out,"200 OK","text/html; charset=utf-8",page,"");
        } else if (method.equals("POST") && path.equals("/pair")) {
            if (!"6".equals(headers.get("content-length")) || !"1".equals(headers.get("x-tw-pair"))) {
                status(out,"400 Bad Request");
                return;
            }
            byte[] body = new byte[6];
            new DataInputStream(in).readFully(body);
            String result = authenticate(new String(body,StandardCharsets.US_ASCII));
            if (result == null) {
                reply(out,"200 OK","text/plain",new byte[0],
                    "Set-Cookie: " + cookie + "; Path=/; HttpOnly; SameSite=Strict\r\n");
            } else status(out,result);
        } else if (method.equals("POST") && path.equals("/leave") && "1".equals(headers.get("x-tw-pair"))) {
            reply(out,"200 OK","text/plain",new byte[0],
                "Set-Cookie: tw_session=; Max-Age=0; Path=/; HttpOnly; SameSite=Strict\r\n");
        } else if (method.equals("GET") && path.equals("/stream.mjpg")) {
            String cookies = headers.get("cookie");
            if (cookies == null || !Arrays.asList(cookies.split(";\\s*")).contains(cookie)) {
                status(out,"401 Unauthorized");
                return;
            }
            if (viewers.get() >= MAX_VIEWERS) { status(out,"503 Busy"); return; }
            if (viewers.incrementAndGet() > MAX_VIEWERS) {
                viewers.decrementAndGet();
                status(out,"503 Busy");
                return;
            }
            try { stream(out); }
            finally {
                synchronized (frames) {
                    if (viewers.decrementAndGet()==0) latest = null;
                }
            }
        } else status(out, "404 Not Found");
    }

    private synchronized String authenticate(String attempt) {
        long now = System.nanoTime();
        while (!failures.isEmpty() && now-failures.peekFirst() >= WINDOW) failures.removeFirst();
        if (failures.size()>=6) return "429 Too Many Requests";
        if (code.equals(attempt)) return null;
        failures.addLast(now);
        return "401 Unauthorized";
    }

    private void stream(OutputStream out) throws IOException, InterruptedException {
        ascii(out,"HTTP/1.1 200 OK\r\n"+ COMMON +
                "Content-Type: multipart/x-mixed-replace; boundary="+BOUNDARY+"\r\n\r\n");
        out.flush();
        Frame last = null;
        while (running) {
            Frame f;
            synchronized(frames) {
                while (running && (latest==null || latest==last)) {
                    frames.wait(6000);
                    if (latest==null || latest==last) return;
                }
                if (!running) return;
                f = latest;
            }
            ascii(out,"--"+BOUNDARY+"\r\nContent-Type: image/jpeg\r\nContent-Length: "+ f.jpeg.length+
                    "\r\nX-Rotation: "+f.degrees+"\r\n\r\n");
            out.write(f.jpeg);
            ascii(out,"\r\n");
            out.flush();
            last = f;
        }
    }

    void publish(byte[] jpeg, int degrees) {
        synchronized (frames) {
            if (!running || viewers.get()==0) return;
            latest = new Frame(jpeg, degrees);
            frames.notifyAll();
        }
    }

    void clearFrame() { synchronized(frames) { latest = null; } }

    private static void ascii(OutputStream out, String value) throws IOException {
        out.write(value.getBytes(StandardCharsets.US_ASCII));
    }
    private static void reply(OutputStream out, String status, String type, byte[] body, String extra) throws IOException {
        ascii(out,"HTTP/1.1 "+status+"\r\n"+COMMON+extra+"Content-Type: "+type+"\r\nContent-Length: "+body.length+"\r\n\r\n");
        out.write(body);
        out.flush();
    }
    private static void status(OutputStream out, String status) throws IOException {
        reply(out,status,"text/plain",status.getBytes(StandardCharsets.US_ASCII),"");
    }
    private static void closeSocket(Socket s) { try { s.close(); } catch(IOException ignored) {} }
    @Override public void close() {
        running = false;
        try { listener.close(); } catch (IOException ignored) {}
        synchronized (frames) { latest = null; frames.notifyAll(); }
        for (Socket s : clients) closeSocket(s);
        workers.shutdownNow();
    }
}
