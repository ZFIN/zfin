package org.zfin.datatransfer.ensembl;

import com.sun.net.httpserver.HttpServer;
import org.junit.Test;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/** The resume of a dropped download, against a loopback server (no database, no network). */
public class ResumingHttpStreamTest {

    private static final byte[] BODY = "0123456789abcdefghijklmnopqrstuvwxyz0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ".getBytes(StandardCharsets.US_ASCII);

    /** First request: announces all bytes, sends 20, drops. Later requests: {@code honourRange} answers 206 with the rest, else 200 with everything. */
    private static String readThroughADrop(boolean honourRange) throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/f", ex -> {
            int n = requests.incrementAndGet();
            String range = ex.getRequestHeaders().getFirst("Range");
            try (OutputStream out = ex.getResponseBody()) {
                if (n == 1) {
                    ex.sendResponseHeaders(200, BODY.length);
                    out.write(BODY, 0, 20);
                    out.flush();
                    ex.getHttpContext().getServer();   // closing the exchange early below ends the body short
                    ex.close();
                } else if (honourRange && range != null) {
                    int from = Integer.parseInt(range.replaceAll("[^0-9]", ""));
                    ex.sendResponseHeaders(206, BODY.length - from);
                    out.write(BODY, from, BODY.length - from);
                } else {
                    ex.sendResponseHeaders(200, BODY.length);
                    out.write(BODY);
                }
            } catch (java.io.IOException ignored) {
            }
        });
        server.start();
        try (InputStream in = new EnsemblLoadTask.ResumingHttpStream("http://127.0.0.1:" + server.getAddress().getPort() + "/f")) {
            assertNotNull(in);
            return new String(in.readAllBytes(), StandardCharsets.US_ASCII);
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void aResumeThatAnswers206ContinuesWhereItStopped() throws Exception {
        assertEquals(new String(BODY, StandardCharsets.US_ASCII), readThroughADrop(true));
    }

    @Test
    public void aResumeThatAnswers200SkipsWhatTheReaderAlreadyHasInsteadOfSplicingIt() throws Exception {
        // review 4928524542: the server ignored Range and sent the whole body again
        assertEquals(new String(BODY, StandardCharsets.US_ASCII), readThroughADrop(false));
    }
}
