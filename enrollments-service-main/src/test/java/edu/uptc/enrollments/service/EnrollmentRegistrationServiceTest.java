package edu.uptc.enrollments.service;

import edu.uptc.enrollments.dto.request.CreateEnrollmentRequest;
import edu.uptc.enrollments.dto.response.EnrollmentRegistrationResult;
import edu.uptc.enrollments.dto.response.EnrollmentResponse;
import edu.uptc.enrollments.entity.Enrollment;
import edu.uptc.enrollments.entity.EnrollmentStatus;
import edu.uptc.enrollments.exception.AlreadyEnrolledException;
import edu.uptc.enrollments.exception.BadRequestException;
import edu.uptc.enrollments.exception.CourseFullException;
import edu.uptc.enrollments.exception.IdempotencyPayloadMismatchException;
import edu.uptc.enrollments.mapper.EnrollmentMapper;
import edu.uptc.enrollments.repository.EnrollmentRepository;
import edu.uptc.enrollments.service.impl.EnrollmentTransactionalWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EnrollmentRegistrationServiceTest {

    @Mock
    private EnrollmentPreconditionsValidator enrollmentPreconditionsValidator;

    @Mock
    private EnrollmentTransactionalWriter enrollmentTransactionalWriter;

    @Mock
    private EnrollmentRepository enrollmentRepository;

    @Mock
    private EnrollmentMapper enrollmentMapper;

    @InjectMocks
    private EnrollmentRegistrationService registrationService;

    @Test
    void register_whenNoHeader_validatesAndWritesWithoutIdempotency() {
        CreateEnrollmentRequest request = request();
        CoursePreconditionData courseData = new CoursePreconditionData(30, "2026-2");
        EnrollmentResponse response = response();
        when(enrollmentPreconditionsValidator.validateForCreation(12L, 7L)).thenReturn(courseData);
        when(enrollmentTransactionalWriter.saveNewEnrollment(request, courseData, null, null))
                .thenReturn(response);

        EnrollmentRegistrationResult result = registrationService.register(request, null);

        assertFalse(result.replay());
        assertSame(response, result.response());
        verify(enrollmentRepository, never()).findByIdempotencyKey(any());
    }

    @Test
    void register_whenKeyWasUsedWithSamePayload_returnsReplayWithoutValidation() {
        CreateEnrollmentRequest request = request();
        String fingerprint = fingerprint(request);
        Enrollment previous = previousEnrollment("key-1", fingerprint);
        EnrollmentResponse response = response();
        when(enrollmentRepository.findByIdempotencyKey("key-1")).thenReturn(Optional.of(previous));
        when(enrollmentMapper.toResponse(previous)).thenReturn(response);

        EnrollmentRegistrationResult result = registrationService.register(request, "key-1");

        assertTrue(result.replay());
        assertSame(response, result.response());
        verifyNoInteractions(enrollmentPreconditionsValidator, enrollmentTransactionalWriter);
    }

    @Test
    void register_whenKeyWasUsedWithDifferentPayload_throwsMismatchException() {
        CreateEnrollmentRequest request = request();
        Enrollment previous = previousEnrollment("key-1", "different-fingerprint");
        when(enrollmentRepository.findByIdempotencyKey("key-1")).thenReturn(Optional.of(previous));

        assertThrows(IdempotencyPayloadMismatchException.class,
                () -> registrationService.register(request, "key-1"));

        verifyNoInteractions(enrollmentPreconditionsValidator, enrollmentTransactionalWriter);
    }

    @Test
    void register_whenNoSeatLeft_propagatesCourseFullException() {
        CreateEnrollmentRequest request = request();
        CoursePreconditionData courseData = new CoursePreconditionData(1, "2026-2");
        when(enrollmentPreconditionsValidator.validateForCreation(12L, 7L)).thenReturn(courseData);
        when(enrollmentTransactionalWriter.saveNewEnrollment(eq(request), eq(courseData), isNull(), isNull()))
                .thenThrow(new CourseFullException("No seats left for course 7"));

        assertThrows(CourseFullException.class, () -> registrationService.register(request, null));
    }

    @Test
    void register_whenUniqueConstraintFailsWithoutKey_throwsAlreadyEnrolled() {
        CreateEnrollmentRequest request = request();
        CoursePreconditionData courseData = new CoursePreconditionData(30, "2026-2");
        when(enrollmentPreconditionsValidator.validateForCreation(12L, 7L)).thenReturn(courseData);
        when(enrollmentTransactionalWriter.saveNewEnrollment(request, courseData, null, null))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));

        assertThrows(AlreadyEnrolledException.class, () -> registrationService.register(request, null));

        verify(enrollmentRepository, never()).findByIdempotencyKey(any());
    }

    @Test
    void register_whenInsertRaceWithSameKey_resolvesToReplay() {
        CreateEnrollmentRequest request = request();
        String fingerprint = fingerprint(request);
        Enrollment previous = previousEnrollment("key-1", fingerprint);
        CoursePreconditionData courseData = new CoursePreconditionData(30, "2026-2");
        EnrollmentResponse response = response();

        when(enrollmentRepository.findByIdempotencyKey("key-1"))
                .thenReturn(Optional.empty(), Optional.of(previous));
        when(enrollmentPreconditionsValidator.validateForCreation(12L, 7L)).thenReturn(courseData);
        when(enrollmentTransactionalWriter.saveNewEnrollment(request, courseData, "key-1", fingerprint))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));
        when(enrollmentMapper.toResponse(previous)).thenReturn(response);

        EnrollmentRegistrationResult result = registrationService.register(request, "key-1");

        assertTrue(result.replay());
        assertSame(response, result.response());
    }

    @Test
    void register_whenKeyExceedsMaximumLength_throwsBadRequest() {
        String longKey = "k".repeat(65);

        assertThrows(BadRequestException.class, () -> registrationService.register(request(), longKey));

        verifyNoInteractions(enrollmentPreconditionsValidator, enrollmentTransactionalWriter, enrollmentRepository);
    }

    private CreateEnrollmentRequest request() {
        return new CreateEnrollmentRequest(
                12L, 7L, "2026-2", EnrollmentStatus.ACTIVE, LocalDate.now(), "Regular enrollment");
    }

    private EnrollmentResponse response() {
        return new EnrollmentResponse(
                1L, 12L, 7L, "2026-2", EnrollmentStatus.ACTIVE, LocalDate.now(), List.of());
    }

    private Enrollment previousEnrollment(String key, String fingerprint) {
        Enrollment enrollment = new Enrollment(
                1L, 12L, 7L, "2026-2", EnrollmentStatus.ACTIVE, LocalDate.now());
        enrollment.setIdempotencyKey(key);
        enrollment.setIdempotencyFingerprint(fingerprint);
        return enrollment;
    }

    private String fingerprint(CreateEnrollmentRequest request) {
        try {
            String payload = String.join("|",
                    String.valueOf(request.studentId()),
                    String.valueOf(request.courseId()),
                    request.period(),
                    request.status().name(),
                    request.enrollmentDate().toString(),
                    request.reason().trim());
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
