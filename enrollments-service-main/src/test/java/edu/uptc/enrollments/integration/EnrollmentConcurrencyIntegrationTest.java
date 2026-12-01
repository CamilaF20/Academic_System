package edu.uptc.enrollments.integration;

import edu.uptc.enrollments.dto.request.CreateEnrollmentRequest;
import edu.uptc.enrollments.dto.response.EnrollmentRegistrationResult;
import edu.uptc.enrollments.entity.EnrollmentStatus;
import edu.uptc.enrollments.exception.AlreadyEnrolledException;
import edu.uptc.enrollments.exception.CourseFullException;
import edu.uptc.enrollments.repository.CourseSeatsRepository;
import edu.uptc.enrollments.repository.EnrollmentRepository;
import edu.uptc.enrollments.service.CoursePreconditionData;
import edu.uptc.enrollments.service.EnrollmentPreconditionsValidator;
import edu.uptc.enrollments.service.EnrollmentRegistrationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@Tag("integration")
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "spring.sql.init.mode=never",
        "spring.jpa.hibernate.ddl-auto=update",
        "spring.datasource.hikari.maximum-pool-size=25"
})
class EnrollmentConcurrencyIntegrationTest {

    private static final long COURSE_ID = 7L;
    private static final String PERIOD = "2026-2";

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void configureDataSource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @MockBean
    private EnrollmentPreconditionsValidator enrollmentPreconditionsValidator;

    @Autowired
    private EnrollmentRegistrationService enrollmentRegistrationService;

    @Autowired
    private EnrollmentRepository enrollmentRepository;

    @Autowired
    private CourseSeatsRepository courseSeatsRepository;

    @BeforeEach
    void cleanDatabase() {
        enrollmentRepository.deleteAll();
        courseSeatsRepository.deleteAll();
    }

    @Test
    void concurrentRegistrations_whenOnlyOneSeatExists_createsExactlyOneEnrollment() throws Exception {
        when(enrollmentPreconditionsValidator.validateForCreation(anyLong(), eq(COURSE_ID)))
                .thenReturn(new CoursePreconditionData(1, PERIOD));

        int attempts = 20;
        ExecutorService executor = Executors.newFixedThreadPool(attempts);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<EnrollmentRegistrationResult>> futures = new ArrayList<>();

        try {
            for (int studentNumber = 1; studentNumber <= attempts; studentNumber++) {
                long studentId = studentNumber;
                futures.add(executor.submit(() -> {
                    start.await();
                    return enrollmentRegistrationService.register(
                            requestFor(studentId), null);
                }));
            }
            start.countDown();

            int created = 0;
            int conflicts = 0;
            for (Future<EnrollmentRegistrationResult> future : futures) {
                try {
                    future.get();
                    created++;
                } catch (ExecutionException ex) {
                    if (ex.getCause() instanceof CourseFullException) {
                        conflicts++;
                    } else {
                        throw new AssertionError("Unexpected registration failure", ex.getCause());
                    }
                }
            }

            assertEquals(1, created);
            assertEquals(19, conflicts);
        } finally {
            executor.shutdownNow();
        }

        assertEquals(0, courseSeatsRepository.findSeatsByCourseId(COURSE_ID).orElseThrow().seatsLeft());
        assertEquals(1, enrollmentRepository.count());
    }

    @Test
    void register_whenSameKeyIsUsedTwice_replaysTheOriginalEnrollment() {
        when(enrollmentPreconditionsValidator.validateForCreation(anyLong(), eq(COURSE_ID)))
                .thenReturn(new CoursePreconditionData(1, PERIOD));
        CreateEnrollmentRequest request = requestFor(1L);

        EnrollmentRegistrationResult first = enrollmentRegistrationService.register(request, "key-1");
        EnrollmentRegistrationResult second = enrollmentRegistrationService.register(request, "key-1");

        assertFalse(first.replay());
        assertTrue(second.replay());
        assertEquals(first.response().id(), second.response().id());
        assertEquals(0, courseSeatsRepository.findSeatsByCourseId(COURSE_ID).orElseThrow().seatsLeft());
        assertEquals(1, enrollmentRepository.count());
    }

    @Test
    void register_whenUniqueConstraintFails_rollsBackTheReservedSeat() {
        when(enrollmentPreconditionsValidator.validateForCreation(anyLong(), eq(COURSE_ID)))
                .thenReturn(new CoursePreconditionData(2, PERIOD));
        CreateEnrollmentRequest request = requestFor(1L);

        enrollmentRegistrationService.register(request, null);

        assertThrows(AlreadyEnrolledException.class,
                () -> enrollmentRegistrationService.register(request, null));

        assertEquals(1, courseSeatsRepository.findSeatsByCourseId(COURSE_ID).orElseThrow().seatsLeft());
        assertEquals(1, enrollmentRepository.count());
    }

    private CreateEnrollmentRequest requestFor(long studentId) {
        return new CreateEnrollmentRequest(
                studentId, COURSE_ID, PERIOD, EnrollmentStatus.ACTIVE, null, "Regular enrollment");
    }
}
