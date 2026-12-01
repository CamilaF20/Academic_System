package edu.uptc.enrollments.service;

import edu.uptc.enrollments.entity.Enrollment;
import edu.uptc.enrollments.entity.EnrollmentStatus;
import edu.uptc.enrollments.exception.CourseFullException;
import edu.uptc.enrollments.exception.ResourceNotFoundException;
import edu.uptc.enrollments.repository.CourseSeatsRepository;
import edu.uptc.enrollments.repository.EnrollmentRepository;
import edu.uptc.enrollments.service.impl.EnrollmentStatusChangeService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EnrollmentStatusChangeServiceTest {

    @Mock
    private EnrollmentRepository enrollmentRepository;

    @Mock
    private CourseSeatsRepository courseSeatsRepository;

    @InjectMocks
    private EnrollmentStatusChangeService statusChangeService;

    @Test
    void cancel_whenEnrollmentIsActive_recordsHistoryAndReleasesSeat() {
        Enrollment enrollment = enrollment(1L, 7L, EnrollmentStatus.ACTIVE);
        when(enrollmentRepository.findById(1L)).thenReturn(Optional.of(enrollment));

        statusChangeService.cancel(1L);

        assertEquals(EnrollmentStatus.CANCELLED, enrollment.getStatus());
        assertEquals("Cancelled via DELETE", enrollment.getStatusHistory().get(0).getReason());
        verify(courseSeatsRepository).releaseSeat(7L);
        verify(courseSeatsRepository, never()).takeSeat(any());
        verify(enrollmentRepository).save(enrollment);
    }

    @Test
    void cancel_whenAlreadyCancelled_doesNotReleaseSeatOrWriteHistory() {
        Enrollment enrollment = enrollment(1L, 7L, EnrollmentStatus.CANCELLED);
        when(enrollmentRepository.findById(1L)).thenReturn(Optional.of(enrollment));

        statusChangeService.cancel(1L);

        verifyNoInteractions(courseSeatsRepository);
        verify(enrollmentRepository, never()).save(any());
        assertEquals(0, enrollment.getStatusHistory().size());
    }

    @Test
    void cancel_whenEnrollmentDoesNotExist_throwsNotFound() {
        when(enrollmentRepository.findById(999L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> statusChangeService.cancel(999L));

        verifyNoInteractions(courseSeatsRepository);
    }

    @Test
    void changeStatus_whenCancelledAndNoSeatLeft_throwsCourseFullWithoutChangingStatus() {
        Enrollment enrollment = enrollment(1L, 7L, EnrollmentStatus.CANCELLED);
        when(courseSeatsRepository.takeSeat(7L)).thenReturn(0);

        assertThrows(CourseFullException.class,
                () -> statusChangeService.changeStatus(enrollment, EnrollmentStatus.ACTIVE, 7L, "Retake"));

        assertEquals(EnrollmentStatus.CANCELLED, enrollment.getStatus());
        assertEquals(0, enrollment.getStatusHistory().size());
        verify(enrollmentRepository, never()).save(any());
    }

    @Test
    void changeStatus_whenCourseChanges_movesSeatWithoutNewHistory() {
        Enrollment enrollment = enrollment(1L, 7L, EnrollmentStatus.ACTIVE);
        when(courseSeatsRepository.releaseSeat(7L)).thenReturn(1);
        when(courseSeatsRepository.takeSeat(8L)).thenReturn(1);

        statusChangeService.changeStatus(enrollment, EnrollmentStatus.ACTIVE, 8L, "Schedule change");

        assertEquals(8L, enrollment.getCourseId());
        assertEquals(0, enrollment.getStatusHistory().size());
        InOrder order = inOrder(courseSeatsRepository, enrollmentRepository);
        order.verify(courseSeatsRepository).releaseSeat(7L);
        order.verify(courseSeatsRepository).takeSeat(8L);
        order.verify(enrollmentRepository).save(enrollment);
    }

    private Enrollment enrollment(Long id, Long courseId, EnrollmentStatus status) {
        return new Enrollment(id, 12L, courseId, "2026-2", status, LocalDate.now());
    }
}
