package edu.uptc.enrollments.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import edu.uptc.enrollments.client.CourseCatalogClient;
import edu.uptc.enrollments.client.CourseReference;
import edu.uptc.enrollments.client.ReferenceStatus;
import edu.uptc.enrollments.client.StudentDirectoryClient;
import edu.uptc.enrollments.client.StudentReference;
import edu.uptc.enrollments.exception.DependencyUnavailableException;
import edu.uptc.enrollments.exception.ReferencedResourceInactiveException;
import edu.uptc.enrollments.exception.ReferencedResourceNotFoundException;
import edu.uptc.enrollments.service.impl.EnrollmentPreconditionsValidatorImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class EnrollmentPreconditionsValidatorTest {

    @Mock
    private StudentDirectoryClient studentDirectoryClient;

    @Mock
    private CourseCatalogClient courseCatalogClient;

    @InjectMocks
    private EnrollmentPreconditionsValidatorImpl validator;

    @Test
    void validateForCreation_whenReferencesAreValid_returnsCourseData() {
        when(studentDirectoryClient.findById(12L))
                .thenReturn(new StudentReference(12L, ReferenceStatus.ACTIVE));
        when(courseCatalogClient.findById(7L))
                .thenReturn(new CourseReference(7L, 30, "2026-2", ReferenceStatus.ACTIVE));

        CoursePreconditionData result = validator.validateForCreation(12L, 7L);

        assertEquals(30, result.capacity());
        assertEquals("2026-2", result.period());
    }

    @Test
    void validateForCreation_whenStudentDoesNotExist_doesNotQueryCourse() {
        when(studentDirectoryClient.findById(99L)).thenThrow(
                new ReferencedResourceNotFoundException("No existe: student 99", "StudentNotFound"));

        assertThrows(ReferencedResourceNotFoundException.class,
                () -> validator.validateForCreation(99L, 7L));

        verify(courseCatalogClient, never()).findById(any());
    }

    @Test
    void validateForCreation_whenCourseIsInactive_propagatesInactiveException() {
        when(studentDirectoryClient.findById(12L))
                .thenReturn(new StudentReference(12L, ReferenceStatus.ACTIVE));
        when(courseCatalogClient.findById(7L)).thenThrow(
                new ReferencedResourceInactiveException("Course 7 is INACTIVE", "CourseInactive"));

        ReferencedResourceInactiveException ex = assertThrows(ReferencedResourceInactiveException.class,
                () -> validator.validateForCreation(12L, 7L));

        assertEquals("CourseInactive", ex.getErrorType());
    }

    @Test
    void validateForCreation_whenDependencyIsUnavailable_propagatesDependencyException() {
        when(studentDirectoryClient.findById(12L)).thenThrow(
                new DependencyUnavailableException("Dependency unavailable: students-service", null));

        DependencyUnavailableException ex = assertThrows(DependencyUnavailableException.class,
                () -> validator.validateForCreation(12L, 7L));

        assertEquals("DependencyUnavailable", ex.getErrorType());
        verify(courseCatalogClient, never()).findById(any());
    }
}
