package edu.uptc.enrollments.repository;

import edu.uptc.enrollments.dto.response.CourseSeatsResponse;
import edu.uptc.enrollments.entity.CourseSeats;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/** Atomic seat operations backed by PostgreSQL. */
@Repository
public interface CourseSeatsRepository extends JpaRepository<CourseSeats, Long> {

    @Modifying
    @Query(value = """
            INSERT INTO course_seats (course_id, capacity, seats_left)
            VALUES (:courseId, :capacity, GREATEST(:capacity - :alreadyTaken, 0))
            ON CONFLICT (course_id) DO NOTHING
            """, nativeQuery = true)
    int initSeatsIfAbsent(@Param("courseId") Long courseId,
                          @Param("capacity") Integer capacity,
                          @Param("alreadyTaken") long alreadyTaken);

    @Modifying
    @Query(value = """
            UPDATE course_seats
            SET seats_left = seats_left - 1
            WHERE course_id = :courseId AND seats_left > 0
            """, nativeQuery = true)
    int takeSeat(@Param("courseId") Long courseId);

    @Modifying
    @Query(value = """
            UPDATE course_seats
            SET seats_left = LEAST(capacity, seats_left + 1)
            WHERE course_id = :courseId
            """, nativeQuery = true)
    int releaseSeat(@Param("courseId") Long courseId);

    @Query("""
            SELECT new edu.uptc.enrollments.dto.response.CourseSeatsResponse(
                    courseSeats.courseId, courseSeats.capacity, courseSeats.seatsLeft)
            FROM CourseSeats courseSeats
            WHERE courseSeats.courseId = :courseId
            """)
    Optional<CourseSeatsResponse> findSeatsByCourseId(@Param("courseId") Long courseId);
}
