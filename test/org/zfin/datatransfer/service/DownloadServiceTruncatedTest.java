package org.zfin.datatransfer.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.file.Files;
import java.util.zip.GZIPOutputStream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** A download whose body is shorter than its Content-Length must fail and leave no file behind. */
public class DownloadServiceTruncatedTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private HttpServer server;
    private byte[] body;
    private int declaredLength;   // -1: chunked
    private int sentLength;

    @Before
    public void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, declaredLength < 0 ? 0 : declaredLength);   // 0: chunked
            OutputStream out = exchange.getResponseBody();
            out.write(body, 0, sentLength);
            out.flush();
            try {
                exchange.close();   // with fewer bytes than declared, this drops the connection
            } catch (RuntimeException ignored) {
                // the server complains about the short body; the client has seen what it needs to
            }
        });
        server.start();
    }

    @After
    public void stopServer() {
        server.stop(0);
    }

    private URL url(String path) throws Exception {
        return new URL("http://127.0.0.1:" + server.getAddress().getPort() + path);
    }

    private void serve(byte[] bytes, int declared, int sent) {
        body = bytes;
        declaredLength = declared;
        sentLength = sent;
    }

    private static byte[] bytes(int n) {
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) {
            b[i] = (byte) (i % 251);
        }
        return b;
    }

    @Test
    public void shortBodyFailsAndLeavesNoFile() throws Exception {
        serve(bytes(100000), 100000, 40000);
        File local = new File(folder.getRoot(), "local.bin");
        RuntimeException e = assertThrows(RuntimeException.class,
                () -> new DownloadService().downloadFileIfChanged(local, url("/file")));
        String message = String.valueOf(e.getCause() == null ? e.getMessage() : e.getCause().getMessage());
        assertTrue(message, message.contains("/file") && message.contains("100000") && message.contains("40000"));
        assertFalse("partial file must be deleted", local.exists());
    }

    @Test
    public void fullBodySucceeds() throws Exception {
        serve(bytes(100000), 100000, 100000);
        File local = new File(folder.getRoot(), "local.bin");
        new DownloadService().downloadFileIfChanged(local, url("/file"));
        assertArrayEquals(body, Files.readAllBytes(local.toPath()));
    }

    @Test
    public void chunkedBodyHasNoLengthToCheck() throws Exception {
        serve(bytes(70000), -1, 70000);
        File local = new File(folder.getRoot(), "local.bin");
        new DownloadService().downloadFileIfChanged(local, url("/file"));
        assertEquals(70000, local.length());
    }

    @Test
    public void gzipDownloadIsDecompressedAndCheckedAgainstTheCompressedLength() throws Exception {
        byte[] plain = bytes(50000);
        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(gz)) {
            out.write(plain);
        }
        byte[] compressed = gz.toByteArray();

        serve(compressed, compressed.length, compressed.length);
        File ok = new File(folder.getRoot(), "ok.txt");
        new DownloadService().downloadFile(ok, url("/file.gz"), false);
        assertArrayEquals(plain, Files.readAllBytes(ok.toPath()));

        // cut exactly after the last compressed byte it would send: the plain bytes are all there but
        // the connection was short. (Dropping the 8-byte trailer is caught by the gzip reader itself.)
        serve(compressed, compressed.length + 10, compressed.length);
        File cut = new File(folder.getRoot(), "cut.txt");
        assertThrows(RuntimeException.class, () -> new DownloadService().downloadFile(cut, url("/file.gz"), false));
        assertFalse(cut.exists());
    }

    /*
     * A read that fails part way through the body. Since JDK 25 this is how HttpURLConnection reports a
     * body shorter than its Content-Length ("Premature EOF"); before that it gave a clean end of stream,
     * which the length check after the copy catches. A dropped connection (SocketException) looks the same
     * on any JDK. These use a connection that fails after a set number of bytes, so they do not depend on
     * which JDK runs them.
     */

    @Test
    public void readFailureWithKnownLengthFailsAndLeavesNoFile() throws Exception {
        File local = new File(folder.getRoot(), "local.bin");
        RuntimeException e = assertThrows(RuntimeException.class,
                () -> new DownloadService().downloadFileHttp(local, failingAfter(bytes(100000), 30000, 100000), false, false));
        String message = e.getCause().getMessage();
        assertTrue(message, message.contains("/file") && message.contains("100000") && message.contains("received 30000"));
        assertTrue(e.getCause().getCause() instanceof SocketException);
        assertFalse("partial file must be deleted", local.exists());
    }

    @Test
    public void readFailureWithoutLengthDoesNotKeepThePartialFileAsTheExistingCopy() throws Exception {
        // a dropped connection used to be taken as "could not connect, use the existing file", but the
        // existing file had already been overwritten with the partial body
        File local = new File(folder.getRoot(), "local.bin");
        Files.write(local.toPath(), bytes(500));
        RuntimeException e = assertThrows(RuntimeException.class,
                () -> new DownloadService().downloadFileHttp(local, failingAfter(bytes(100000), 30000, -1), false, false));
        assertTrue(e.getCause().getMessage(), e.getCause().getMessage().contains("length unknown"));
        assertFalse("partial file must be deleted", local.exists());
    }

    /** An http URL whose connection serves {@code body} with the given Content-Length and breaks after {@code failAfter} bytes. */
    private static URL failingAfter(byte[] body, int failAfter, long contentLength) throws Exception {
        URLStreamHandler handler = new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(URL u) {
                return new HttpURLConnection(u) {
                    @Override
                    public InputStream getInputStream() {
                        return new InputStream() {
                            private int position;

                            @Override
                            public int read() throws IOException {
                                if (position == failAfter) {
                                    throw new SocketException("Connection reset");
                                }
                                return body[position++] & 0xff;
                            }
                        };
                    }

                    @Override
                    public long getContentLengthLong() {
                        return contentLength;
                    }

                    @Override
                    public void connect() {
                    }

                    @Override
                    public void disconnect() {
                    }

                    @Override
                    public boolean usingProxy() {
                        return false;
                    }
                };
            }
        };
        return new URL("http", "download.invalid", 80, "/file", handler);
    }
}
