package edu.uptc.enrollments.service;

/** Validates that the student and course referenced by a new enrollment exist and are active. */
public interface EnrollmentPreconditionsValidator {

    CoursePreconditionData validateForCreation(Long studentId, Long courseId);
}
