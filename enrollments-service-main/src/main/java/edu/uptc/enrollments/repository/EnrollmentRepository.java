package edu.uptc.enrollments.repository;

import edu.uptc.enrollments.entity.Enrollment;
import edu.uptc.enrollments.entity.EnrollmentStatus;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface EnrollmentRepository extends JpaRepository<Enrollment, Long>, JpaSpecificationExecutor<Enrollment> {

    @Query("SELECT DISTINCT e FROM Enrollment e LEFT JOIN FETCH e.grades WHERE e.studentId = :studentId")
    List<Enrollment> findByStudentIdWithGrades(@Param("studentId") Long studentId);

    @Query("SELECT DISTINCT e FROM Enrollment e LEFT JOIN FETCH e.grades LEFT JOIN FETCH e.statusHistory WHERE e.id = :id")
    Optional<Enrollment> findByIdWithDetails(@Param("id") Long id);

    long countByCourseIdAndStatusIn(Long courseId, List<EnrollmentStatus> statuses);

    @EntityGraph(attributePaths = "grades")
    Optional<Enrollment> findByIdempotencyKey(String idempotencyKey);
    
    @Query("""
            SELECT COUNT(e) > 0 FROM Enrollment e
            WHERE e.studentId = :studentId
              AND e.courseId = :courseId
              AND e.period = :period
              AND e.status <> edu.uptc.enrollments.entity.EnrollmentStatus.CANCELLED
              AND e.id <> :enrollmentId
            """)
    boolean existsActiveDuplicate(@Param("studentId") Long studentId,
                                  @Param("courseId") Long courseId,
                                  @Param("period") String period,
                                  @Param("enrollmentId") Long enrollmentId);
}
