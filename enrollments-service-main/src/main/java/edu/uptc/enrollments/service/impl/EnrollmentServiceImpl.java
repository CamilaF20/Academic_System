package edu.uptc.enrollments.service.impl;

import edu.uptc.enrollments.dto.common.PagedResponse;
import edu.uptc.enrollments.dto.request.CreateEnrollmentRequest;
import edu.uptc.enrollments.dto.request.UpdateEnrollmentRequest;
import edu.uptc.enrollments.dto.response.CourseSeatsResponse;
import edu.uptc.enrollments.dto.response.EnrollmentDetailResponse;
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
import edu.uptc.enrollments.repository.specification.EnrollmentSpecification;
import edu.uptc.enrollments.service.EnrollmentRegistrationService;
import edu.uptc.enrollments.service.EnrollmentService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class EnrollmentServiceImpl implements EnrollmentService {

    private final EnrollmentRepository enrollmentRepository;
    private final CourseSeatsRepository courseSeatsRepository;
    private final EnrollmentMapper enrollmentMapper;
    private final EnrollmentRegistrationService enrollmentRegistrationService;
    private final EnrollmentStatusChangeService enrollmentStatusChangeService;

    public EnrollmentServiceImpl(EnrollmentRepository enrollmentRepository,
                                 CourseSeatsRepository courseSeatsRepository,
                                 EnrollmentMapper enrollmentMapper,
                                 EnrollmentRegistrationService enrollmentRegistrationService,
                                 EnrollmentStatusChangeService enrollmentStatusChangeService) {
        this.enrollmentRepository = enrollmentRepository;
        this.courseSeatsRepository = courseSeatsRepository;
        this.enrollmentMapper = enrollmentMapper;
        this.enrollmentRegistrationService = enrollmentRegistrationService;
        this.enrollmentStatusChangeService = enrollmentStatusChangeService;
    }

    @Override
    public EnrollmentRegistrationResult createEnrollment(CreateEnrollmentRequest request, String idempotencyKey) {
        return enrollmentRegistrationService.register(request, idempotencyKey);
    }

    @Override
    @Transactional(readOnly = true)
    public PagedResponse<EnrollmentResponse> getEnrollments(
            Long studentId,
            Long courseId,
            EnrollmentStatus status,
            String period,
            int pageNumber,
            int pageSize,
            String sortBy,
            String sortDirection,
            Boolean unpaged
    ) {
        Specification<Enrollment> spec = EnrollmentSpecification.withFilters(studentId, courseId, status, period);
        Sort.Direction direction = "desc".equalsIgnoreCase(sortDirection) ? Sort.Direction.DESC : Sort.Direction.ASC;
        String validSortBy = (sortBy == null || sortBy.isBlank()) ? "id" : sortBy;
        Sort sort = Sort.by(direction, validSortBy);

        if (Boolean.TRUE.equals(unpaged)) {
            List<Enrollment> list = enrollmentRepository.findAll(spec, sort);
            return PagedResponse.unpaged(enrollmentMapper.toResponseList(list));
        }

        int validPageNumber = Math.max(0, pageNumber);
        int validPageSize = pageSize > 0 ? pageSize : 10;
        Pageable pageable = PageRequest.of(validPageNumber, validPageSize, sort);

        Page<Enrollment> page = enrollmentRepository.findAll(spec, pageable);
        return PagedResponse.fromPage(page.map(enrollmentMapper::toResponse));
    }

    @Override
    @Transactional(readOnly = true)
    public EnrollmentDetailResponse getEnrollmentById(Long id) {
        Enrollment enrollment = enrollmentRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("Enrollment with id " + id + " was not found"));
        return enrollmentMapper.toDetailResponse(enrollment);
    }

    @Override
    @Transactional
    public EnrollmentResponse updateEnrollment(Long id, UpdateEnrollmentRequest request) {
        Enrollment enrollment = enrollmentRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Enrollment with id " + id + " was not found"));

        boolean courseChanged = !enrollment.getCourseId().equals(request.courseId());
        boolean studentChanged = !enrollment.getStudentId().equals(request.studentId());
        boolean periodChanged = !enrollment.getPeriod().equals(request.period());

        if ((courseChanged || studentChanged || periodChanged) &&
                enrollmentRepository.existsActiveDuplicate(
                        request.studentId(), request.courseId(), request.period(), id)) {
            throw new AlreadyEnrolledException(String.format(
                    "Student %d is already enrolled in course %d for period %s",
                    request.studentId(), request.courseId(), request.period()));
        }

        String reason = request.reason() == null ? "" : request.reason().trim();
        if (enrollment.getStatus() != request.status() && reason.isBlank()) {
            throw new BadRequestException("Reason is required when changing enrollment status");
        }

        enrollmentStatusChangeService.changeStatus(enrollment, request.status(), request.courseId(), reason);

        enrollment.setStudentId(request.studentId());
        enrollment.setPeriod(request.period());
        if (request.enrollmentDate() != null) {
            enrollment.setEnrollmentDate(request.enrollmentDate());
        }

        Enrollment updatedEnrollment = enrollmentRepository.save(enrollment);
        return enrollmentMapper.toResponse(updatedEnrollment);
    }

    @Override
    @Transactional
    public void deleteEnrollment(Long id) {
        enrollmentStatusChangeService.cancel(id);
    }

    @Override
    @Transactional(readOnly = true)
    public CourseSeatsResponse getCourseSeats(Long courseId) {
        return courseSeatsRepository.findSeatsByCourseId(courseId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Course seats for course " + courseId + " were not found"));
    }
}
