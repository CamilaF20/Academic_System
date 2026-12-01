package edu.uptc.enrollments.client;

/** Minimal student data required to validate an enrollment. */
public record StudentReference(Long id, ReferenceStatus status) {
}
