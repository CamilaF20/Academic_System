package edu.uptc.enrollments.exception;

/** A referenced student or course does not exist in the remote service. */
public class ReferencedResourceNotFoundException extends RuntimeException {

    private final String errorType;

    public ReferencedResourceNotFoundException(String message, String errorType) {
        super(message);
        this.errorType = errorType;
    }

    public String getErrorType() {
        return errorType;
    }
}
