package edu.uptc.enrollments.client;

/**
 * Reads the minimal student data needed before creating an enrollment.
 * A 404 raises {@link edu.uptc.enrollments.exception.ReferencedResourceNotFoundException};
 * an INACTIVE record raises {@link edu.uptc.enrollments.exception.ReferencedResourceInactiveException};
 * timeouts, connection errors and 5xx responses are retried once and then raise
 * {@link edu.uptc.enrollments.exception.DependencyUnavailableException}. Other 4xx responses are
 * not retried and also raise {@link edu.uptc.enrollments.exception.DependencyUnavailableException}.
 */
public interface StudentDirectoryClient {

    StudentReference findById(Long id);
}
