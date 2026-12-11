package org.zfin.db.snapshot;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Passes bytes through to a file while counting lines and computing the md5 of
 * everything except the newlines. For a file of per-row hashes that gives the row
 * count and the table's content hash in the same pass that writes the file.
 */
public class DigestCountingStream extends FilterOutputStream {
    private final MessageDigest md5;
    private long lines;

    public DigestCountingStream(OutputStream out) {
        super(out);
        try {
            md5 = MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void write(int b) throws IOException {
        out.write(b);
        if (b == '\n') {
            lines++;
        } else {
            md5.update((byte) b);
        }
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
        out.write(b, off, len);
        int start = off;
        int end = off + len;
        for (int i = off; i < end; i++) {
            if (b[i] == '\n') {
                if (i > start) {
                    md5.update(b, start, i - start);
                }
                lines++;
                start = i + 1;
            }
        }
        if (end > start) {
            md5.update(b, start, end - start);
        }
    }

    public long lines() {
        return lines;
    }

    /** Hex md5 of the bytes seen, newlines left out; "" if no line was written (matches an empty table). */
    public String hexDigest() {
        if (lines == 0) {
            return "";
        }
        byte[] d = md5.digest();
        StringBuilder sb = new StringBuilder(32);
        for (byte x : d) {
            sb.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
        }
        return sb.toString();
    }
}
