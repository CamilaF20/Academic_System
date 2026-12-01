package edu.uptc.enrollments.client;

import edu.uptc.enrollments.exception.ReferencedResourceInactiveException;
import org.springframework.web.client.RestClient;

/** RestClient implementation of {@link CourseCatalogClient}. */
public class RestCourseCatalogClient extends RemoteServiceClient implements CourseCatalogClient {

    private static final String COURSE_PATH = "/api/courses/{id}";
    private static final String NOT_FOUND_MESSAGE_PREFIX = "No existe: course ";
    private static final String NOT_FOUND_ERROR_TYPE = "CourseNotFound";
    private static final String INACTIVE_ERROR_TYPE = "CourseInactive";
    private static final String DEPENDENCY_NAME = "subjects-service";

    private final RestClient restClient;

    public RestCourseCatalogClient(RestClient restClient) {
        this.restClient = restClient;
    }

    @Override
    public CourseReference findById(Long id) {
        CourseReference course = executeWithRetry(
                () -> requestCourse(id),
                NOT_FOUND_MESSAGE_PREFIX + id,
                NOT_FOUND_ERROR_TYPE,
                DEPENDENCY_NAME);
        if (course.status() == ReferenceStatus.INACTIVE) {
            throw new ReferencedResourceInactiveException(
                    "Course " + id + " is INACTIVE", INACTIVE_ERROR_TYPE);
        }
        return course;
    }

    private CourseReference requestCourse(Long id) {
        return restClient.get()
                .uri(uriBuilder -> uriBuilder.path(COURSE_PATH).build(id))
                .headers(TraceHeaderPropagator::applyCurrentTraceId)
                .retrieve()
                .body(CourseReference.class);
    }
}
