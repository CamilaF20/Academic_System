package edu.uptc.enrollments.exception;

/** The student already has a non-cancelled enrollment for the same course and period. */
public class AlreadyEnrolledException extends RuntimeException {

    public static final String ERROR_TYPE = "AlreadyEnrolled";

    public AlreadyEnrolledException(String message) {
        super(message);
    }
}
