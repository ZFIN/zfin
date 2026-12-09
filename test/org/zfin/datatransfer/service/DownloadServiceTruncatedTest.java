package org.zfin.datatransfer.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URL;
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
}
