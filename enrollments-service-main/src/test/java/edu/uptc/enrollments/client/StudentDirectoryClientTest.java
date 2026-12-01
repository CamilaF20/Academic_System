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

class StudentDirectoryClientTest {

    private static final String BASE_URL = "http://students";
    private static final String STUDENT_URL = BASE_URL + "/api/students/12";
    private static final String ACTIVE_BODY = "{\"id\":12,\"status\":\"ACTIVE\"}";

    private MockRestServiceServer server;
    private StudentDirectoryClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new RestStudentDirectoryClient(builder.baseUrl(BASE_URL).build());
    }

    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void findById_whenStudentExists_returnsMinimalReference() {
        server.expect(requestTo(STUDENT_URL))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(ACTIVE_BODY, MediaType.APPLICATION_JSON));

        StudentReference result = client.findById(12L);

        assertEquals(12L, result.id());
        assertEquals(ReferenceStatus.ACTIVE, result.status());
        server.verify();
    }

    @Test
    void findById_whenStudentDoesNotExist_throwsNotFoundException() {
        server.expect(requestTo(STUDENT_URL))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        ReferencedResourceNotFoundException ex = assertThrows(
                ReferencedResourceNotFoundException.class, () -> client.findById(12L));

        assertEquals("No existe: student 12", ex.getMessage());
        assertEquals("StudentNotFound", ex.getErrorType());
        server.verify();
    }

    @Test
    void findById_whenStudentIsInactive_throwsInactiveException() {
        server.expect(requestTo(STUDENT_URL))
                .andRespond(withSuccess("{\"id\":12,\"status\":\"INACTIVE\"}", MediaType.APPLICATION_JSON));

        ReferencedResourceInactiveException ex = assertThrows(
                ReferencedResourceInactiveException.class, () -> client.findById(12L));

        assertEquals("Student 12 is INACTIVE", ex.getMessage());
        assertEquals("StudentInactive", ex.getErrorType());
        server.verify();
    }

    @Test
    void findById_whenFirstServerErrorThenSuccess_retriesOnce() {
        server.expect(requestTo(STUDENT_URL)).andRespond(withServerError());
        server.expect(requestTo(STUDENT_URL))
                .andRespond(withSuccess(ACTIVE_BODY, MediaType.APPLICATION_JSON));

        StudentReference result = client.findById(12L);

        assertEquals(ReferenceStatus.ACTIVE, result.status());
        server.verify();
    }

    @Test
    void findById_whenServerErrorPersists_throwsDependencyUnavailable() {
        server.expect(requestTo(STUDENT_URL)).andRespond(withServerError());
        server.expect(requestTo(STUDENT_URL)).andRespond(withServerError());

        DependencyUnavailableException ex = assertThrows(
                DependencyUnavailableException.class, () -> client.findById(12L));

        assertEquals("DependencyUnavailable", ex.getErrorType());
        server.verify();
    }

    @Test
    void findById_whenRemoteReturnsBadRequest_doesNotRetry() {
        server.expect(requestTo(STUDENT_URL))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST));

        DependencyUnavailableException ex = assertThrows(
                DependencyUnavailableException.class, () -> client.findById(12L));

        assertEquals("Unexpected response from students-service: 400", ex.getMessage());
        server.verify();
    }

    @Test
    void findById_whenReadTimesOut_retriesOnceThenThrowsDependencyUnavailable() {
        server.expect(requestTo(STUDENT_URL)).andRespond(timesOut());
        server.expect(requestTo(STUDENT_URL)).andRespond(timesOut());

        DependencyUnavailableException ex = assertThrows(
                DependencyUnavailableException.class, () -> client.findById(12L));

        assertEquals("Dependency unavailable: students-service", ex.getMessage());
        server.verify();
    }

    @Test
    void findById_whenTraceHeaderIsPresent_propagatesIt() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(TraceHeaderPropagator.TRACE_HEADER, "trace-123");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        server.expect(requestTo(STUDENT_URL))
                .andExpect(header(TraceHeaderPropagator.TRACE_HEADER, "trace-123"))
                .andRespond(withSuccess(ACTIVE_BODY, MediaType.APPLICATION_JSON));

        client.findById(12L);

        server.verify();
    }

    private ResponseCreator timesOut() {
        return request -> {
            throw new ResourceAccessException("Read timed out");
        };
    }
}
