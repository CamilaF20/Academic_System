package edu.uptc.enrollments.exception;

/** A referenced student or course is INACTIVE in the remote service. */
public class ReferencedResourceInactiveException extends RuntimeException {

    private final String errorType;

    public ReferencedResourceInactiveException(String message, String errorType) {
        super(message);
        this.errorType = errorType;
    }

    public String getErrorType() {
        return errorType;
    }
}
