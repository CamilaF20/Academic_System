package edu.uptc.enrollments.service;

import edu.uptc.enrollments.dto.common.PagedResponse;
import edu.uptc.enrollments.dto.request.CreateEnrollmentRequest;
import edu.uptc.enrollments.dto.request.UpdateEnrollmentRequest;
import edu.uptc.enrollments.dto.response.CourseSeatsResponse;
import edu.uptc.enrollments.dto.response.EnrollmentRegistrationResult;
import edu.uptc.enrollments.dto.response.EnrollmentResponse;
import edu.uptc.enrollments.entity.Enrollment;
import edu.uptc.enrollments.entity.EnrollmentStatus;
import edu.uptc.enrollments.exception.AlreadyEnrolledException;
import edu.uptc.enrollments.exception.BadRequestException;
import edu.uptc.enrollments.exception.ResourceNotFoundException;
import edu.uptc.enrollments.mapper.EnrollmentMapper;
import edu.uptc.enrollments.repository.CourseSeatsRepository;
import edu.uptc.enrollments.repository.EnrollmentRepository;
import edu.uptc.enrollments.service.impl.EnrollmentServiceImpl;
import edu.uptc.enrollments.service.impl.EnrollmentStatusChangeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EnrollmentServiceTest {

    @Mock
    private EnrollmentRepository enrollmentRepository;

    @Mock
    private CourseSeatsRepository courseSeatsRepository;

    @Mock
    private EnrollmentMapper enrollmentMapper;

    @Mock
    private EnrollmentRegistrationService enrollmentRegistrationService;

    @Mock
    private EnrollmentStatusChangeService enrollmentStatusChangeService;

    @InjectMocks
    private EnrollmentServiceImpl enrollmentService;

    private Enrollment sampleEnrollment;
    private EnrollmentResponse sampleResponse;

    @BeforeEach
    void setUp() {
        sampleEnrollment = new Enrollment(
                1L, 12L, 7L, "2026-2", EnrollmentStatus.ACTIVE, LocalDate.now());
        sampleResponse = new EnrollmentResponse(
                1L, 12L, 7L, "2026-2", EnrollmentStatus.ACTIVE, LocalDate.now(), List.of());
    }

    @Test
    void createEnrollment_delegatesRegistrationWithIdempotencyKey() {
        CreateEnrollmentRequest request = new CreateEnrollmentRequest(
                12L, 7L, "2026-2", EnrollmentStatus.ACTIVE, LocalDate.now(), "Regular enrollment");
        EnrollmentRegistrationResult expected = new EnrollmentRegistrationResult(sampleResponse, false);
        when(enrollmentRegistrationService.register(request, "key-1")).thenReturn(expected);

        EnrollmentRegistrationResult result = enrollmentService.createEnrollment(request, "key-1");

        assertSame(expected, result);
        verify(enrollmentRegistrationService).register(request, "key-1");
    }

    @Test
    void updateEnrollment_whenStatusChanges_delegatesToStatusChangeService() {
        UpdateEnrollmentRequest request = new UpdateEnrollmentRequest(
                12L, 7L, "2026-2", EnrollmentStatus.CANCELLED, LocalDate.now(), "Schedule conflict");
        when(enrollmentRepository.findById(1L)).thenReturn(Optional.of(sampleEnrollment));
        when(enrollmentRepository.save(sampleEnrollment)).thenReturn(sampleEnrollment);
        when(enrollmentMapper.toResponse(sampleEnrollment)).thenReturn(sampleResponse);

        EnrollmentResponse result = enrollmentService.updateEnrollment(1L, request);

        assertEquals(sampleResponse, result);
        verify(enrollmentStatusChangeService).changeStatus(
                sampleEnrollment, EnrollmentStatus.CANCELLED, 7L, "Schedule conflict");
    }

    @Test
    void updateEnrollment_whenStatusChangesWithoutReason_throwsBadRequest() {
        UpdateEnrollmentRequest request = new UpdateEnrollmentRequest(
                12L, 7L, "2026-2", EnrollmentStatus.CANCELLED, LocalDate.now(), " ");
        when(enrollmentRepository.findById(1L)).thenReturn(Optional.of(sampleEnrollment));

        assertThrows(BadRequestException.class, () -> enrollmentService.updateEnrollment(1L, request));

        verifyNoInteractions(enrollmentStatusChangeService);
        verify(enrollmentRepository, never()).save(sampleEnrollment);
    }

    @Test
    void updateEnrollment_whenActiveDuplicateExists_throwsAlreadyEnrolled() {
        UpdateEnrollmentRequest request = new UpdateEnrollmentRequest(
                12L, 8L, "2026-2", EnrollmentStatus.ACTIVE, LocalDate.now(), null);
        when(enrollmentRepository.findById(1L)).thenReturn(Optional.of(sampleEnrollment));
        when(enrollmentRepository.existsActiveDuplicate(12L, 8L, "2026-2", 1L)).thenReturn(true);

        assertThrows(AlreadyEnrolledException.class, () -> enrollmentService.updateEnrollment(1L, request));

        verifyNoInteractions(enrollmentStatusChangeService);
    }

    @Test
    void getEnrollmentById_whenNotFound_throwsResourceNotFound() {
        when(enrollmentRepository.findByIdWithDetails(999L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> enrollmentService.getEnrollmentById(999L));
    }

    @Test
    void getCourseSeats_whenCourseHasNoSeatRecord_throwsResourceNotFound() {
        when(courseSeatsRepository.findSeatsByCourseId(9L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> enrollmentService.getCourseSeats(9L));
    }

    @Test
    void getCourseSeats_whenSeatRecordExists_returnsIt() {
        CourseSeatsResponse seats = new CourseSeatsResponse(7L, 30, 12);
        when(courseSeatsRepository.findSeatsByCourseId(7L)).thenReturn(Optional.of(seats));

        assertEquals(seats, enrollmentService.getCourseSeats(7L));
    }

    @Test
    void getEnrollments_whenUnpaged_returnsCompleteList() {
        PagedResponse<EnrollmentResponse> expected = PagedResponse.unpaged(List.of(sampleResponse));
        when(enrollmentRepository.findAll(any(Specification.class), any(Sort.class)))
                .thenReturn(List.of(sampleEnrollment));
        when(enrollmentMapper.toResponseList(List.of(sampleEnrollment))).thenReturn(List.of(sampleResponse));

        PagedResponse<EnrollmentResponse> result = enrollmentService.getEnrollments(
                null, null, null, null, 0, 10, "id", "asc", true);

        assertEquals(expected, result);
    }
}
