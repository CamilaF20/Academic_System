package edu.uptc.enrollments.service;

import edu.uptc.enrollments.dto.request.CreateEnrollmentRequest;
import edu.uptc.enrollments.dto.response.EnrollmentResponse;
import edu.uptc.enrollments.entity.Enrollment;
import edu.uptc.enrollments.entity.EnrollmentStatus;
import edu.uptc.enrollments.exception.BadRequestException;
import edu.uptc.enrollments.exception.CourseFullException;
import edu.uptc.enrollments.mapper.EnrollmentMapper;
import edu.uptc.enrollments.repository.CourseSeatsRepository;
import edu.uptc.enrollments.repository.EnrollmentRepository;
import edu.uptc.enrollments.service.impl.EnrollmentTransactionalWriter;
import edu.uptc.enrollments.service.CoursePreconditionData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EnrollmentTransactionalWriterTest {

    @Mock
    private EnrollmentRepository enrollmentRepository;

    @Mock
    private CourseSeatsRepository courseSeatsRepository;

    @Mock
    private EnrollmentMapper enrollmentMapper;

    @InjectMocks
    private EnrollmentTransactionalWriter writer;

    @Test
    void saveNewEnrollment_whenSeatIsAvailable_reservesSeatAndSavesEnrollment() {
        CreateEnrollmentRequest request = new CreateEnrollmentRequest(
                12L, 7L, "2026-2", EnrollmentStatus.ACTIVE, LocalDate.now(), "Regular enrollment");
        Enrollment enrollment = new Enrollment(12L, 7L, "2026-2", EnrollmentStatus.ACTIVE, LocalDate.now());
        EnrollmentResponse response = new EnrollmentResponse(
                1L, 12L, 7L, "2026-2", EnrollmentStatus.ACTIVE, LocalDate.now(), List.of());
        CoursePreconditionData courseData = new CoursePreconditionData(30, "2026-2");

        when(enrollmentMapper.toEntity(request)).thenReturn(enrollment);
        when(enrollmentRepository.countByCourseIdAndStatusIn(7L, EnrollmentStatus.seatConsumingStatuses()))
                .thenReturn(3L);
        when(courseSeatsRepository.initSeatsIfAbsent(7L, 30, 3L)).thenReturn(1);
        when(courseSeatsRepository.takeSeat(7L)).thenReturn(1);
        when(enrollmentRepository.save(enrollment)).thenReturn(enrollment);
        when(enrollmentMapper.toResponse(enrollment)).thenReturn(response);

        EnrollmentResponse result = writer.saveNewEnrollment(request, courseData, "key-1", "fingerprint");

        assertEquals("key-1", enrollment.getIdempotencyKey());
        assertEquals("fingerprint", enrollment.getIdempotencyFingerprint());
        assertEquals("Regular enrollment", enrollment.getStatusHistory().get(0).getReason());
        assertEquals(response, result);

        InOrder order = inOrder(courseSeatsRepository, enrollmentRepository);
        order.verify(courseSeatsRepository).initSeatsIfAbsent(7L, 30, 3L);
        order.verify(courseSeatsRepository).takeSeat(7L);
        order.verify(enrollmentRepository).save(enrollment);
    }

    @Test
    void saveNewEnrollment_whenNoSeatLeft_throwsCourseFullAndDoesNotSave() {
        CreateEnrollmentRequest request = new CreateEnrollmentRequest(
                12L, 7L, "2026-2", EnrollmentStatus.ACTIVE, LocalDate.now(), null);
        Enrollment enrollment = new Enrollment(12L, 7L, "2026-2", EnrollmentStatus.ACTIVE, LocalDate.now());
        CoursePreconditionData courseData = new CoursePreconditionData(30, "2026-2");

        when(enrollmentMapper.toEntity(request)).thenReturn(enrollment);
        when(enrollmentRepository.countByCourseIdAndStatusIn(7L, EnrollmentStatus.seatConsumingStatuses()))
                .thenReturn(30L);
        when(courseSeatsRepository.initSeatsIfAbsent(7L, 30, 30L)).thenReturn(1);
        when(courseSeatsRepository.takeSeat(7L)).thenReturn(0);

        assertThrows(CourseFullException.class,
                () -> writer.saveNewEnrollment(request, courseData, null, null));

        verify(enrollmentRepository, never()).save(any());
    }

    @Test
    void saveNewEnrollment_whenStatusIsCancelled_doesNotTouchSeats() {
        CreateEnrollmentRequest request = new CreateEnrollmentRequest(
                12L, 7L, "2026-2", EnrollmentStatus.CANCELLED, LocalDate.now(), null);
        Enrollment enrollment = new Enrollment(12L, 7L, "2026-2", EnrollmentStatus.CANCELLED, LocalDate.now());
        EnrollmentResponse response = new EnrollmentResponse(
                1L, 12L, 7L, "2026-2", EnrollmentStatus.CANCELLED, LocalDate.now(), List.of());

        when(enrollmentMapper.toEntity(request)).thenReturn(enrollment);
        when(enrollmentRepository.save(enrollment)).thenReturn(enrollment);
        when(enrollmentMapper.toResponse(enrollment)).thenReturn(response);

        writer.saveNewEnrollment(request, new CoursePreconditionData(30, "2026-2"), null, null);

        verifyNoInteractions(courseSeatsRepository);
    }

    @Test
    void saveNewEnrollment_whenCapacityIsMissing_throwsBadRequest() {
        CreateEnrollmentRequest request = new CreateEnrollmentRequest(
                12L, 7L, "2026-2", EnrollmentStatus.ACTIVE, LocalDate.now(), null);
        Enrollment enrollment = new Enrollment(12L, 7L, "2026-2", EnrollmentStatus.ACTIVE, LocalDate.now());

        when(enrollmentMapper.toEntity(request)).thenReturn(enrollment);

        assertThrows(BadRequestException.class,
                () -> writer.saveNewEnrollment(request, new CoursePreconditionData(null, "2026-2"), null, null));

        verifyNoInteractions(courseSeatsRepository);
    }
}
