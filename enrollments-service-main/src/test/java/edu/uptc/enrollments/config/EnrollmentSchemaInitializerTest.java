package edu.uptc.enrollments.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class EnrollmentSchemaInitializerTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    @Test
    void run_createsActiveDuplicateAndIdempotencyIndexes() {
        EnrollmentSchemaInitializer initializer = new EnrollmentSchemaInitializer(jdbcTemplate);

        initializer.run(null);

        verify(jdbcTemplate).execute(contains("WHERE status <> 'CANCELLED'"));
        verify(jdbcTemplate).execute(contains("ON enrollments (idempotency_key)"));
    }

    @Test
    void run_whenExistingRowsConflict_logsErrorAndKeepsStartupRunning() {
        doThrow(new DataIntegrityViolationException("duplicate key"))
                .when(jdbcTemplate).execute(anyString());
        EnrollmentSchemaInitializer initializer = new EnrollmentSchemaInitializer(jdbcTemplate);

        assertDoesNotThrow(() -> initializer.run(null));
    }
}
