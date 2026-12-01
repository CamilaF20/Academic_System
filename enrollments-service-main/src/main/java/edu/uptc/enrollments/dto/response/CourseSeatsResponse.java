package edu.uptc.enrollments.dto.response;

/** Current seat availability for a course. */
public record CourseSeatsResponse(Long courseId, Integer capacity, Integer seatsLeft) {
}
