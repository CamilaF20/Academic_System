package edu.uptc.enrollments.exception;

/** The course has no remaining seats for a new enrollment. */
public class CourseFullException extends RuntimeException {

    public static final String ERROR_TYPE = "CupoAgotado";

    public CourseFullException(String message) {
        super(message);
    }
}
