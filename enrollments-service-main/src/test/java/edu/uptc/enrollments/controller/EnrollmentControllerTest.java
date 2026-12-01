package edu.uptc.enrollments.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.uptc.enrollments.dto.common.PagedResponse;
import edu.uptc.enrollments.dto.request.CreateEnrollmentRequest;
import edu.uptc.enrollments.dto.response.CourseSeatsResponse;
import edu.uptc.enrollments.dto.response.EnrollmentRegistrationResult;
import edu.uptc.enrollments.dto.response.EnrollmentResponse;
import edu.uptc.enrollments.dto.response.GradeResponse;
import edu.uptc.enrollments.entity.EnrollmentStatus;
import edu.uptc.enrollments.exception.AlreadyEnrolledException;
import edu.uptc.enrollments.exception.CourseFullException;
import edu.uptc.enrollments.exception.DependencyUnavailableException;
import edu.uptc.enrollments.exception.IdempotencyPayloadMismatchException;
import edu.uptc.enrollments.exception.ReferencedResourceInactiveException;
import edu.uptc.enrollments.exception.ReferencedResourceNotFoundException;
import edu.uptc.enrollments.exception.ResourceNotFoundException;
import edu.uptc.enrollments.service.EnrollmentService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(EnrollmentController.class)
class EnrollmentControllerTest {

    private static final String VALID_ENROLLMENT_JSON = """
            {"studentId":12,"courseId":7,"period":"2026-2","status":"ACTIVE"}
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private EnrollmentService enrollmentService;

    @Test
    @DisplayName("GET /api/enrollments should return paginated response with 200 OK")
    void getEnrollments_ReturnsPagedResponse() throws Exception {
        GradeResponse grade = new GradeResponse(1L, 45L, "Midterm 1", BigDecimal.valueOf(4.2), BigDecimal.valueOf(30.0));
        EnrollmentResponse enrollment = new EnrollmentResponse(
                45L, 12L, 7L, "2026-2", EnrollmentStatus.ACTIVE, LocalDate.parse("2026-08-20"), List.of(grade));
        PagedResponse<EnrollmentResponse> pagedResponse = new PagedResponse<>(
                List.of(enrollment), 0, 10, 1, 1);

        when(enrollmentService.getEnrollments(any(), any(), any(), any(), eq(0), eq(10), eq("id"), eq("asc"), eq(false)))
                .thenReturn(pagedResponse);

        mockMvc.perform(get("/api/enrollments")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pageNumber").value(0))
                .andExpect(jsonPath("$.pageSize").value(10))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(45))
                .andExpect(jsonPath("$.content[0].studentId").value(12))
                .andExpect(jsonPath("$.content[0].courseId").value(7))
                .andExpect(jsonPath("$.content[0].grades[0].type").value("Midterm 1"));
    }

    @Test
    @DisplayName("GET /api/enrollments?studentId=12 critical contract check for API Gateway /detalle")
    void getEnrollments_WithStudentId_ReturnsGradesList() throws Exception {
        GradeResponse grade1 = new GradeResponse(1L, 45L, "Midterm 1", BigDecimal.valueOf(4.2), BigDecimal.valueOf(30.0));
        EnrollmentResponse enrollment = new EnrollmentResponse(
                45L, 12L, 7L, "2026-2", EnrollmentStatus.ACTIVE, LocalDate.parse("2026-08-20"), List.of(grade1));
        PagedResponse<EnrollmentResponse> pagedResponse = new PagedResponse<>(
                List.of(enrollment), 0, 10, 1, 1);

        when(enrollmentService.getEnrollments(eq(12L), any(), any(), any(), eq(0), eq(10), eq("id"), eq("asc"), eq(false)))
                .thenReturn(pagedResponse);

        mockMvc.perform(get("/api/enrollments")
                        .param("studentId", "12")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].studentId").value(12))
                .andExpect(jsonPath("$.content[0].courseId").value(7))
                .andExpect(jsonPath("$.content[0].grades").isArray())
                .andExpect(jsonPath("$.content[0].grades[0].value").value(4.2));
    }

    @Test
    @DisplayName("POST /api/enrollments with invalid payload should return 400 Bad Request")
    void createEnrollment_InvalidPayload_ReturnsBadRequest() throws Exception {
        CreateEnrollmentRequest invalidRequest = new CreateEnrollmentRequest(
                null, -1L, "", null, null, null);

        mockMvc.perform(post("/api/enrollments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    @DisplayName("GET /api/enrollments/{id} when not found should return 404 with standard error body")
    void getEnrollmentById_NotFound_ReturnsNotFoundJson() throws Exception {
        when(enrollmentService.getEnrollmentById(999L))
                .thenThrow(new ResourceNotFoundException("Enrollment with id 999 was not found"));

        mockMvc.perform(get("/api/enrollments/999")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("Not Found"))
                .andExpect(jsonPath("$.message").value("Enrollment with id 999 was not found"))
                .andExpect(jsonPath("$.path").value("/api/enrollments/999"))
                .andExpect(jsonPath("$.timestamp").isNotEmpty());
    }

    @Test
    @DisplayName("POST /api/enrollments with an unknown student should return 422")
    void createEnrollment_StudentNotFound_ReturnsUnprocessableEntity() throws Exception {
        when(enrollmentService.createEnrollment(any(), any())).thenThrow(
                new ReferencedResourceNotFoundException("No existe: student 99", "StudentNotFound"));

        mockMvc.perform(post("/api/enrollments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_ENROLLMENT_JSON))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.error").value("Unprocessable Entity"))
                .andExpect(jsonPath("$.message").value("No existe: student 99"))
                .andExpect(request().attribute("errorType", "StudentNotFound"));
    }

    @Test
    @DisplayName("POST /api/enrollments with an INACTIVE course should return 422")
    void createEnrollment_CourseInactive_ReturnsUnprocessableEntity() throws Exception {
        when(enrollmentService.createEnrollment(any(), any())).thenThrow(
                new ReferencedResourceInactiveException("Course 7 is INACTIVE", "CourseInactive"));

        mockMvc.perform(post("/api/enrollments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_ENROLLMENT_JSON))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.message").value("Course 7 is INACTIVE"))
                .andExpect(request().attribute("errorType", "CourseInactive"));
    }

    @Test
    @DisplayName("POST /api/enrollments with an unavailable dependency should return 503")
    void createEnrollment_DependencyUnavailable_ReturnsServiceUnavailable() throws Exception {
        when(enrollmentService.createEnrollment(any(), any())).thenThrow(
                new DependencyUnavailableException("Dependency unavailable: subjects-service", null));

        mockMvc.perform(post("/api/enrollments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_ENROLLMENT_JSON))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.error").value("Service Unavailable"))
                .andExpect(jsonPath("$.message").value("Dependency unavailable: subjects-service"))
                .andExpect(request().attribute("errorType", "DependencyUnavailable"));
    }

    @Test
    @DisplayName("POST /api/enrollments with a replayed idempotency key returns 200 and the original enrollment")
    void createEnrollment_IdempotentReplay_ReturnsOk() throws Exception {
        EnrollmentResponse enrollment = new EnrollmentResponse(
                45L, 12L, 7L, "2026-2", EnrollmentStatus.ACTIVE, LocalDate.parse("2026-08-20"), List.of());
        when(enrollmentService.createEnrollment(any(), eq("key-1")))
                .thenReturn(new EnrollmentRegistrationResult(enrollment, true));

        mockMvc.perform(post("/api/enrollments")
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_ENROLLMENT_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(45))
                .andExpect(request().attribute("errorType", "IdempotentReplay"));
    }

    @Test
    @DisplayName("POST /api/enrollments when course is full returns 409 with CupoAgotado")
    void createEnrollment_CourseFull_ReturnsConflict() throws Exception {
        when(enrollmentService.createEnrollment(any(), any()))
                .thenThrow(new CourseFullException("No seats left for course 7"));

        mockMvc.perform(post("/api/enrollments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_ENROLLMENT_JSON))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value("No seats left for course 7"))
                .andExpect(request().attribute("errorType", "CupoAgotado"));
    }

    @Test
    @DisplayName("POST /api/enrollments when student is already enrolled returns 409 with AlreadyEnrolled")
    void createEnrollment_AlreadyEnrolled_ReturnsConflict() throws Exception {
        when(enrollmentService.createEnrollment(any(), any()))
                .thenThrow(new AlreadyEnrolledException("Student 12 is already enrolled"));

        mockMvc.perform(post("/api/enrollments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_ENROLLMENT_JSON))
                .andExpect(status().isConflict())
                .andExpect(request().attribute("errorType", "AlreadyEnrolled"));
    }

    @Test
    @DisplayName("POST /api/enrollments with a reused key and different payload returns 422")
    void createEnrollment_IdempotencyKeyReusedWithDifferentPayload_ReturnsUnprocessableEntity() throws Exception {
        when(enrollmentService.createEnrollment(any(), eq("key-1")))
                .thenThrow(new IdempotencyPayloadMismatchException("Idempotency key was already used"));

        mockMvc.perform(post("/api/enrollments")
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_ENROLLMENT_JSON))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(request().attribute("errorType", "IdempotencyKeyReuse"));
    }

    @Test
    @DisplayName("GET /api/enrollments/courses/{courseId}/seats returns current availability")
    void getCourseSeats_ReturnsSeatAvailability() throws Exception {
        when(enrollmentService.getCourseSeats(7L)).thenReturn(new CourseSeatsResponse(7L, 30, 12));

        mockMvc.perform(get("/api/enrollments/courses/7/seats")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.courseId").value(7))
                .andExpect(jsonPath("$.capacity").value(30))
                .andExpect(jsonPath("$.seatsLeft").value(12));
    }

    @Test
    @DisplayName("GET /api/enrollments/courses/{courseId}/seats when missing returns 404")
    void getCourseSeats_WhenMissing_ReturnsNotFound() throws Exception {
        when(enrollmentService.getCourseSeats(9L))
                .thenThrow(new ResourceNotFoundException("Course seats for course 9 were not found"));

        mockMvc.perform(get("/api/enrollments/courses/9/seats")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    @DisplayName("DELETE /api/enrollments/{id} returns 204 for a logical cancellation")
    void deleteEnrollment_ReturnsNoContent() throws Exception {
        mockMvc.perform(delete("/api/enrollments/1")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNoContent());
    }
}
