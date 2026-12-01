package edu.uptc.enrollments.service.impl;

import edu.uptc.enrollments.client.CourseCatalogClient;
import edu.uptc.enrollments.client.CourseReference;
import edu.uptc.enrollments.client.StudentDirectoryClient;
import edu.uptc.enrollments.service.CoursePreconditionData;
import edu.uptc.enrollments.service.EnrollmentPreconditionsValidator;
import org.springframework.stereotype.Service;

/** Checks remote references through the enrollment clients and returns the course data. */
@Service
public class EnrollmentPreconditionsValidatorImpl implements EnrollmentPreconditionsValidator {

    private final StudentDirectoryClient studentDirectoryClient;
    private final CourseCatalogClient courseCatalogClient;

    public EnrollmentPreconditionsValidatorImpl(StudentDirectoryClient studentDirectoryClient,
                                                CourseCatalogClient courseCatalogClient) {
        this.studentDirectoryClient = studentDirectoryClient;
        this.courseCatalogClient = courseCatalogClient;
    }

    @Override
    public CoursePreconditionData validateForCreation(Long studentId, Long courseId) {
        studentDirectoryClient.findById(studentId);
        CourseReference course = courseCatalogClient.findById(courseId);
        return new CoursePreconditionData(course.capacity(), course.period());
    }
}
