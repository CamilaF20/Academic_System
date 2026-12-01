package edu.uptc.enrollments.client;

import edu.uptc.enrollments.exception.ReferencedResourceInactiveException;
import org.springframework.web.client.RestClient;

/** RestClient implementation of {@link StudentDirectoryClient}. */
public class RestStudentDirectoryClient extends RemoteServiceClient implements StudentDirectoryClient {

    private static final String STUDENT_PATH = "/api/students/{id}";
    private static final String NOT_FOUND_MESSAGE_PREFIX = "No existe: student ";
    private static final String NOT_FOUND_ERROR_TYPE = "StudentNotFound";
    private static final String INACTIVE_ERROR_TYPE = "StudentInactive";
    private static final String DEPENDENCY_NAME = "students-service";

    private final RestClient restClient;

    public RestStudentDirectoryClient(RestClient restClient) {
        this.restClient = restClient;
    }

    @Override
    public StudentReference findById(Long id) {
        StudentReference student = executeWithRetry(
                () -> requestStudent(id),
                NOT_FOUND_MESSAGE_PREFIX + id,
                NOT_FOUND_ERROR_TYPE,
                DEPENDENCY_NAME);
        if (student.status() == ReferenceStatus.INACTIVE) {
            throw new ReferencedResourceInactiveException(
                    "Student " + id + " is INACTIVE", INACTIVE_ERROR_TYPE);
        }
        return student;
    }

    private StudentReference requestStudent(Long id) {
        return restClient.get()
                .uri(uriBuilder -> uriBuilder.path(STUDENT_PATH).build(id))
                .headers(TraceHeaderPropagator::applyCurrentTraceId)
                .retrieve()
                .body(StudentReference.class);
    }
}
