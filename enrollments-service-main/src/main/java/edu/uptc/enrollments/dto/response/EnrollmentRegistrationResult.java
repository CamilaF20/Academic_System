package edu.uptc.enrollments.dto.response;

/** Result of an enrollment request, including whether it came from a previous attempt. */
public record EnrollmentRegistrationResult(EnrollmentResponse response, boolean replay) {
}
