package edu.uptc.enrollments.service.impl;

import edu.uptc.enrollments.entity.Enrollment;
import edu.uptc.enrollments.entity.EnrollmentStatus;
import edu.uptc.enrollments.entity.EnrollmentStatusHistory;
import edu.uptc.enrollments.exception.CourseFullException;
import edu.uptc.enrollments.exception.ResourceNotFoundException;
import edu.uptc.enrollments.repository.CourseSeatsRepository;
import edu.uptc.enrollments.repository.EnrollmentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** Applies enrollment status changes and keeps course seats consistent. */
@Service
public class EnrollmentStatusChangeService {

    private static final String DELETE_REASON = "Cancelled via DELETE";

    private final EnrollmentRepository enrollmentRepository;
    private final CourseSeatsRepository courseSeatsRepository;

    public EnrollmentStatusChangeService(EnrollmentRepository enrollmentRepository,
                                         CourseSeatsRepository courseSeatsRepository) {
        this.enrollmentRepository = enrollmentRepository;
        this.courseSeatsRepository = courseSeatsRepository;
    }

    @Transactional
    public void cancel(Long enrollmentId) {
        Enrollment enrollment = enrollmentRepository.findById(enrollmentId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Enrollment with id " + enrollmentId + " was not found"));
        applyChanges(enrollment, EnrollmentStatus.CANCELLED, enrollment.getCourseId(), DELETE_REASON);
    }

    @Transactional
    public void changeStatus(Enrollment enrollment,
                             EnrollmentStatus targetStatus,
                             Long targetCourseId,
                             String reason) {
        applyChanges(enrollment, targetStatus, targetCourseId, reason);
    }

    private void applyChanges(Enrollment enrollment,
                              EnrollmentStatus targetStatus,
                              Long targetCourseId,
                              String reason) {
        EnrollmentStatus previousStatus = enrollment.getStatus();
        Long previousCourseId = enrollment.getCourseId();
        boolean courseChanged = !previousCourseId.equals(targetCourseId);

        if (previousStatus.consumesSeat() && (!targetStatus.consumesSeat() || courseChanged)) {
            courseSeatsRepository.releaseSeat(previousCourseId);
        }
        // Releasing before taking keeps capacity consistent; the transaction rolls both back if the take fails.
        if (targetStatus.consumesSeat() && (!previousStatus.consumesSeat() || courseChanged)) {
            if (courseSeatsRepository.takeSeat(targetCourseId) == 0) {
                throw new CourseFullException("No seats left for course " + targetCourseId);
            }
        }

        boolean statusChanged = previousStatus != targetStatus;
        if (statusChanged) {
            enrollment.addStatusHistory(new EnrollmentStatusHistory(
                    enrollment,
                    targetStatus,
                    LocalDateTime.now(),
                    reason.trim()
            ));
            enrollment.setStatus(targetStatus);
        }
        if (courseChanged) {
            enrollment.setCourseId(targetCourseId);
        }
        if (statusChanged || courseChanged) {
            enrollmentRepository.save(enrollment);
        }
    }
}
