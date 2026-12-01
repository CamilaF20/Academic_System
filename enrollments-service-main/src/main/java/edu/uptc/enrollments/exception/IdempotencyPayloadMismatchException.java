package edu.uptc.enrollments.exception;

/** An idempotency key was reused with a different enrollment payload. */
public class IdempotencyPayloadMismatchException extends RuntimeException {

    public static final String ERROR_TYPE = "IdempotencyKeyReuse";

    public IdempotencyPayloadMismatchException(String message) {
        super(message);
    }
}
