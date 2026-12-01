package edu.uptc.enrollments.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import edu.uptc.enrollments.exception.DependencyUnavailableException;
import edu.uptc.enrollments.exception.ReferencedResourceInactiveException;
import edu.uptc.enrollments.exception.ReferencedResourceNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class CourseCatalogClientTest {

    private static final String BASE_URL = "http://subjects";
    private static final String COURSE_URL = BASE_URL + "/api/courses/7";
    private static final String ACTIVE_BODY =
            "{\"id\":7,\"capacity\":30,\"period\":\"2026-2\",\"status\":\"ACTIVE\"}";

    private MockRestServiceServer server;
    private CourseCatalogClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new RestCourseCatalogClient(builder.baseUrl(BASE_URL).build());
    }

    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void findById_whenCourseExists_returnsMinimalReference() {
        server.expect(requestTo(COURSE_URL))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(ACTIVE_BODY, MediaType.APPLICATION_JSON));

        CourseReference result = client.findById(7L);

        assertEquals(7L, result.id());
        assertEquals(30, result.capacity());
        assertEquals("2026-2", result.period());
        assertEquals(ReferenceStatus.ACTIVE, result.status());
        server.verify();
    }

    @Test
    void findById_whenCourseDoesNotExist_throwsNotFoundException() {
        server.expect(requestTo(COURSE_URL))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        ReferencedResourceNotFoundException ex = assertThrows(
                ReferencedResourceNotFoundException.class, () -> client.findById(7L));

        assertEquals("No existe: course 7", ex.getMessage());
        assertEquals("CourseNotFound", ex.getErrorType());
        server.verify();
    }

    @Test
    void findById_whenCourseIsInactive_throwsInactiveException() {
        server.expect(requestTo(COURSE_URL)).andRespond(withSuccess(
                "{\"id\":7,\"capacity\":30,\"period\":\"2026-2\",\"status\":\"INACTIVE\"}",
                MediaType.APPLICATION_JSON));

        ReferencedResourceInactiveException ex = assertThrows(
                ReferencedResourceInactiveException.class, () -> client.findById(7L));

        assertEquals("Course 7 is INACTIVE", ex.getMessage());
        assertEquals("CourseInactive", ex.getErrorType());
        server.verify();
    }

    @Test
    void findById_whenFirstServerErrorThenSuccess_retriesOnce() {
        server.expect(requestTo(COURSE_URL)).andRespond(withServerError());
        server.expect(requestTo(COURSE_URL))
                .andRespond(withSuccess(ACTIVE_BODY, MediaType.APPLICATION_JSON));

        CourseReference result = client.findById(7L);

        assertEquals(ReferenceStatus.ACTIVE, result.status());
        server.verify();
    }

    @Test
    void findById_whenServerErrorPersists_throwsDependencyUnavailable() {
        server.expect(requestTo(COURSE_URL)).andRespond(withServerError());
        server.expect(requestTo(COURSE_URL)).andRespond(withServerError());

        DependencyUnavailableException ex = assertThrows(
                DependencyUnavailableException.class, () -> client.findById(7L));

        assertEquals("DependencyUnavailable", ex.getErrorType());
        server.verify();
    }

    @Test
    void findById_whenReadTimesOut_retriesOnceThenThrowsDependencyUnavailable() {
        server.expect(requestTo(COURSE_URL)).andRespond(timesOut());
        server.expect(requestTo(COURSE_URL)).andRespond(timesOut());

        DependencyUnavailableException ex = assertThrows(
                DependencyUnavailableException.class, () -> client.findById(7L));

        assertEquals("Dependency unavailable: subjects-service", ex.getMessage());
        server.verify();
    }

    @Test
    void findById_whenTraceHeaderIsPresent_propagatesIt() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(TraceHeaderPropagator.TRACE_HEADER, "trace-456");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        server.expect(requestTo(COURSE_URL))
                .andExpect(header(TraceHeaderPropagator.TRACE_HEADER, "trace-456"))
                .andRespond(withSuccess(ACTIVE_BODY, MediaType.APPLICATION_JSON));

        client.findById(7L);

        server.verify();
    }

    private ResponseCreator timesOut() {
        return request -> {
            throw new ResourceAccessException("Read timed out");
        };
    }
}
