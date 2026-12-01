package edu.uptc.enrollments.service;

/** Course data returned by remote validation for the next enrollment phase. */
public record CoursePreconditionData(Integer capacity, String period) {
}
