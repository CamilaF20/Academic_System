package edu.uptc.enrollments.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Creates the PostgreSQL integrity indexes that cannot be expressed by Hibernate mappings. */
@Component
@Profile("!test")
public class EnrollmentSchemaInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(EnrollmentSchemaInitializer.class);

    private static final String ACTIVE_INDEX_NAME = "uq_enrollments_active_student_course_period";
    private static final String IDEMPOTENCY_INDEX_NAME = "uq_enrollments_idempotency_key";

    private static final String ACTIVE_INDEX_SQL = """
            CREATE UNIQUE INDEX IF NOT EXISTS uq_enrollments_active_student_course_period
            ON enrollments (student_id, course_id, period)
            WHERE status <> 'CANCELLED'
            """;

    private static final String IDEMPOTENCY_INDEX_SQL = """
            CREATE UNIQUE INDEX IF NOT EXISTS uq_enrollments_idempotency_key
            ON enrollments (idempotency_key)
            """;

    private final JdbcTemplate jdbcTemplate;

    public EnrollmentSchemaInitializer(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        createIndex(ACTIVE_INDEX_NAME, ACTIVE_INDEX_SQL);
        createIndex(IDEMPOTENCY_INDEX_NAME, IDEMPOTENCY_INDEX_SQL);
    }

    private void createIndex(String indexName, String sql) {
        try {
            jdbcTemplate.execute(sql);
        } catch (DataAccessException ex) {
            // Legacy data may already contain duplicates; startup must stay up long enough to clean them.
            log.error("Could not create unique index {} because existing rows conflict. " +
                            "The service will start without this guarantee; clean the data and restart. Database message: {}",
                    indexName, ex.getMessage());
        }
    }
}
