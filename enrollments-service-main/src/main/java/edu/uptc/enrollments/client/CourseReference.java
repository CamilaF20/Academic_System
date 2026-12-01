package edu.uptc.enrollments.client;

/** Minimal course data required to validate an enrollment. */
public record CourseReference(Long id, Integer capacity, String period, ReferenceStatus status) {
}
