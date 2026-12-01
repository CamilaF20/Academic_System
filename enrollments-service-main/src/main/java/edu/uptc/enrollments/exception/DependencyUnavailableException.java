package edu.uptc.enrollments.exception;

/** A remote dependency failed after its single retry or returned an unexpected response. */
public class DependencyUnavailableException extends RuntimeException {

    public static final String ERROR_TYPE = "DependencyUnavailable";

    public DependencyUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }

    public String getErrorType() {
        return ERROR_TYPE;
    }
}
