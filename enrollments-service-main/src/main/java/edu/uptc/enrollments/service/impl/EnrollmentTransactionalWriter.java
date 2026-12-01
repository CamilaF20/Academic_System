package edu.uptc.enrollments.service.impl;

import edu.uptc.enrollments.dto.request.CreateEnrollmentRequest;
import edu.uptc.enrollments.dto.response.EnrollmentResponse;
import edu.uptc.enrollments.entity.Enrollment;
import edu.uptc.enrollments.entity.EnrollmentStatus;
import edu.uptc.enrollments.entity.EnrollmentStatusHistory;
import edu.uptc.enrollments.exception.BadRequestException;
import edu.uptc.enrollments.exception.CourseFullException;
import edu.uptc.enrollments.mapper.EnrollmentMapper;
import edu.uptc.enrollments.repository.CourseSeatsRepository;
import edu.uptc.enrollments.repository.EnrollmentRepository;
import edu.uptc.enrollments.service.CoursePreconditionData;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** Writes a new enrollment and its seat in one database transaction. */
@Component
public class EnrollmentTransactionalWriter {

    private static final String INITIAL_REASON = "Initial enrollment registration";

    private final EnrollmentRepository enrollmentRepository;
    private final CourseSeatsRepository courseSeatsRepository;
    private final EnrollmentMapper enrollmentMapper;

    public EnrollmentTransactionalWriter(EnrollmentRepository enrollmentRepository,
                                         CourseSeatsRepository courseSeatsRepository,
                                         EnrollmentMapper enrollmentMapper) {
        this.enrollmentRepository = enrollmentRepository;
        this.courseSeatsRepository = courseSeatsRepository;
        this.enrollmentMapper = enrollmentMapper;
    }

    @Transactional
    public EnrollmentResponse saveNewEnrollment(CreateEnrollmentRequest request,
                                                CoursePreconditionData courseData,
                                                String idempotencyKey,
                                                String idempotencyFingerprint) {
        Enrollment enrollment = enrollmentMapper.toEntity(request);
        enrollment.setIdempotencyKey(idempotencyKey);
        enrollment.setIdempotencyFingerprint(idempotencyFingerprint);

        if (enrollment.getStatus().consumesSeat()) {
            reserveSeat(enrollment.getCourseId(), courseData);
        }

        String reason = (request.reason() != null && !request.reason().isBlank())
                ? request.reason().trim()
                : INITIAL_REASON;
        enrollment.addStatusHistory(new EnrollmentStatusHistory(
                enrollment,
                enrollment.getStatus(),
                LocalDateTime.now(),
                reason
        ));

        Enrollment savedEnrollment = enrollmentRepository.save(enrollment);
        return enrollmentMapper.toResponse(savedEnrollment);
    }

    private void reserveSeat(Long courseId, CoursePreconditionData courseData) {
        Integer capacity = requireCapacity(courseId, courseData);
        long alreadyTaken = enrollmentRepository.countByCourseIdAndStatusIn(
                courseId, EnrollmentStatus.seatConsumingStatuses());

        courseSeatsRepository.initSeatsIfAbsent(courseId, capacity, alreadyTaken);
        if (courseSeatsRepository.takeSeat(courseId) == 0) {
            throw new CourseFullException("No seats left for course " + courseId);
        }
    }

    private Integer requireCapacity(Long courseId, CoursePreconditionData courseData) {
        if (courseData == null || courseData.capacity() == null || courseData.capacity() < 0) {
            throw new BadRequestException("Course capacity is not available for course " + courseId);
        }
        return courseData.capacity();
    }
}
