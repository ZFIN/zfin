package org.zfin.datatransfer.panther;

/**
 * Refuses a PANTHER file that is empty or looks cut off, before anything is written. A download that stops early
 * leaves a short file; reading it as the complete set would remove every link after the cut.
 */
public final class PantherInputCheck {

    /** Rejected lines above this share of the file mean it is not the file we think it is. */
    static final double MAX_REJECTED_PERCENT = 1.0;

    private PantherInputCheck() {
    }

    /** Thrown for a file the load will not use. */
    public static class RefusedInputException extends RuntimeException {
        public RefusedInputException(String message) {
            super(message);
        }
    }

    /**
     * @throws RefusedInputException if the file has no usable ZFIN lines, ends in the middle of a line, or has too
     *                               many lines that cannot be read
     */
    public static void check(PantherFile.Parsed file) {
        if (file.lines() == 0) {
            throw new RefusedInputException("The PANTHER file is empty.");
        }
        if (file.entries().isEmpty()) {
            throw new RefusedInputException("The PANTHER file has " + file.lines() + " lines but none for a ZFIN gene.");
        }
        if (!file.endsWithNewline()) {
            throw new RefusedInputException("The PANTHER file ends in the middle of a line, so it is probably cut off.");
        }
        if (file.rejected().size() * 100.0 > MAX_REJECTED_PERCENT * file.lines()) {
            throw new RefusedInputException(file.rejected().size() + " of " + file.lines()
                    + " lines in the PANTHER file cannot be read (more than " + MAX_REJECTED_PERCENT
                    + "%); first: line " + file.rejected().get(0).lineNumber() + ", " + file.rejected().get(0).reason());
        }
    }
}
