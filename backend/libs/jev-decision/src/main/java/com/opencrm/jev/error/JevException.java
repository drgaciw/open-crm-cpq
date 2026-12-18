package com.opencrm.jev.error;

/**
 * Base of the Jev failure hierarchy. These never escape {@code JevClient}; they exist so the transport
 * and retry policy can tell failures apart.
 */
public class JevException extends RuntimeException {
    @java.io.Serial
    private static final long serialVersionUID = 6714400534075155913L;

    private final int status;

    public JevException(String message, int status, Throwable cause) {
        super(message, cause);
        this.status = status;
    }

    /** HTTP status, or 0 when the failure was not an HTTP response. */
    public int status() {
        return status;
    }

    public boolean retryable() {
        return false;
    }

    public static final class Authentication extends JevException {
        @java.io.Serial
        private static final long serialVersionUID = -5524097044947844888L;

        public Authentication(String message, int status) {
            super(message, status, null);
        }
    }

    public static final class BadRequest extends JevException {
        @java.io.Serial
        private static final long serialVersionUID = 6423510295431495324L;

        public BadRequest(String message, int status) {
            super(message, status, null);
        }
    }

    public static final class RateLimit extends JevException {
        @java.io.Serial
        private static final long serialVersionUID = 8776641776440818603L;

        private final Long retryAfterSeconds;

        public RateLimit(String message, Long retryAfterSeconds) {
            super(message, 429, null);
            this.retryAfterSeconds = retryAfterSeconds;
        }

        /** Value of the Retry-After header in seconds, or null when absent or unparseable. */
        public Long retryAfterSeconds() {
            return retryAfterSeconds;
        }

        @Override
        public boolean retryable() {
            return true;
        }
    }

    public static final class Server extends JevException {
        @java.io.Serial
        private static final long serialVersionUID = -6092191906302123851L;

        public Server(String message, int status) {
            super(message, status, null);
        }

        @Override
        public boolean retryable() {
            return true;
        }
    }

    public static final class Timeout extends JevException {
        @java.io.Serial
        private static final long serialVersionUID = 1184765670702684947L;

        public Timeout(String message, Throwable cause) {
            super(message, 0, cause);
        }

        @Override
        public boolean retryable() {
            return true;
        }
    }

    public static final class Connection extends JevException {
        @java.io.Serial
        private static final long serialVersionUID = 659893662280902930L;

        public Connection(String message, Throwable cause) {
            super(message, 0, cause);
        }

        @Override
        public boolean retryable() {
            return true;
        }
    }

    /** The response arrived but does not satisfy the answer contract. Never retried. */
    public static final class InvalidAnswer extends JevException {
        @java.io.Serial
        private static final long serialVersionUID = -9108338740604511495L;

        public InvalidAnswer(String message) {
            super(message, 0, null);
        }
    }
}
