package edu.uptc.enrollments.service;

import edu.uptc.enrollments.dto.request.CreateEnrollmentRequest;
import edu.uptc.enrollments.dto.response.EnrollmentRegistrationResult;
import edu.uptc.enrollments.dto.response.EnrollmentResponse;
import edu.uptc.enrollments.entity.Enrollment;
import edu.uptc.enrollments.entity.EnrollmentStatus;
import edu.uptc.enrollments.exception.AlreadyEnrolledException;
import edu.uptc.enrollments.exception.BadRequestException;
import edu.uptc.enrollments.exception.IdempotencyPayloadMismatchException;
import edu.uptc.enrollments.mapper.EnrollmentMapper;
import edu.uptc.enrollments.repository.EnrollmentRepository;
import edu.uptc.enrollments.service.impl.EnrollmentTransactionalWriter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;

/** Orchestrates validation, idempotency and enrollment writing without owning a transaction. */
@Service
public class EnrollmentRegistrationService {

    private static final int IDEMPOTENCY_KEY_MAX_LENGTH = 64;
    private static final String FINGERPRINT_ALGORITHM = "SHA-256";

    private final EnrollmentPreconditionsValidator enrollmentPreconditionsValidator;
    private final EnrollmentTransactionalWriter enrollmentTransactionalWriter;
    private final EnrollmentRepository enrollmentRepository;
    private final EnrollmentMapper enrollmentMapper;

    public EnrollmentRegistrationService(EnrollmentPreconditionsValidator enrollmentPreconditionsValidator,
                                         EnrollmentTransactionalWriter enrollmentTransactionalWriter,
                                         EnrollmentRepository enrollmentRepository,
                                         EnrollmentMapper enrollmentMapper) {
        this.enrollmentPreconditionsValidator = enrollmentPreconditionsValidator;
        this.enrollmentTransactionalWriter = enrollmentTransactionalWriter;
        this.enrollmentRepository = enrollmentRepository;
        this.enrollmentMapper = enrollmentMapper;
    }

    public EnrollmentRegistrationResult register(CreateEnrollmentRequest request, String idempotencyKey) {
        String normalizedKey = normalizeKey(idempotencyKey);
        String fingerprint = normalizedKey == null ? null : fingerprint(request);

        if (normalizedKey != null) {
            Optional<Enrollment> previous = enrollmentRepository.findByIdempotencyKey(normalizedKey);
            if (previous.isPresent()) {
                return replay(previous.get(), fingerprint);
            }
        }

        CoursePreconditionData courseData = enrollmentPreconditionsValidator.validateForCreation(
                request.studentId(), request.courseId());

        try {
            EnrollmentResponse response = enrollmentTransactionalWriter.saveNewEnrollment(
                    request, courseData, normalizedKey, fingerprint);
            return new EnrollmentRegistrationResult(response, false);
        } catch (DataIntegrityViolationException ex) {
            return handleWriteViolation(request, normalizedKey, fingerprint);
        }
    }

    private EnrollmentRegistrationResult handleWriteViolation(CreateEnrollmentRequest request,
                                                              String normalizedKey,
                                                              String fingerprint) {
        // The unique constraint is checked by the database, so the conflict is translated after the writer transaction ends.
        if (normalizedKey != null) {
            Optional<Enrollment> previous = enrollmentRepository.findByIdempotencyKey(normalizedKey);
            if (previous.isPresent()) {
                return replay(previous.get(), fingerprint);
            }
        }
        throw new AlreadyEnrolledException(String.format(
                "Student %d is already enrolled in course %d for period %s",
                request.studentId(), request.courseId(), request.period()));
    }

    private EnrollmentRegistrationResult replay(Enrollment previous, String fingerprint) {
        if (!fingerprint.equals(previous.getIdempotencyFingerprint())) {
            throw new IdempotencyPayloadMismatchException(
                    "Idempotency key was already used with a different enrollment payload");
        }
        return new EnrollmentRegistrationResult(enrollmentMapper.toResponse(previous), true);
    }

    private String normalizeKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return null;
        }
        String normalized = idempotencyKey.trim();
        if (normalized.length() > IDEMPOTENCY_KEY_MAX_LENGTH) {
            throw new BadRequestException("Idempotency-Key must not exceed " + IDEMPOTENCY_KEY_MAX_LENGTH + " characters");
        }
        return normalized;
    }

    private String fingerprint(CreateEnrollmentRequest request) {
        try {
            // The hash compares the canonical payload without storing request data in the database.
            byte[] digest = MessageDigest.getInstance(FINGERPRINT_ALGORITHM)
                    .digest(canonicalPayload(request).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 digest is not available", ex);
        }
    }

    private String canonicalPayload(CreateEnrollmentRequest request) {
        EnrollmentStatus status = request.status() != null ? request.status() : EnrollmentStatus.ACTIVE;
        String enrollmentDate = request.enrollmentDate() == null ? "" : request.enrollmentDate().toString();
        String reason = request.reason() == null ? "" : request.reason().trim();
        return String.join("|",
                String.valueOf(request.studentId()),
                String.valueOf(request.courseId()),
                request.period(),
                status.name(),
                enrollmentDate,
                reason);
    }
}
