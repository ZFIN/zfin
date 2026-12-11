package org.zfin.db.snapshot;

/** A command-line mistake (bad or missing flag, bad table name): reported without a stack trace, exit code 2. */
public class UsageException extends RuntimeException {
    public UsageException(String message) {
        super(message);
    }
}
