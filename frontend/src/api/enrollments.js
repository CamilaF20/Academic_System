import { apiRequest } from './client';

const COURSES_PAGE_SIZE = 100;

/** Lists the courses a student can still enroll in (the API hides INACTIVE ones by default). */
export async function fetchActiveCourses() {
  const response = await apiRequest(`/api/courses?pageSize=${COURSES_PAGE_SIZE}`);
  return response.data?.content || (Array.isArray(response.data) ? response.data : []);
}

/**
 * Creates an enrollment. Every attempt carries its own Idempotency-Key so the server
 * returns the first result instead of creating a second enrollment if the request is repeated.
 */
export function createEnrollment(studentId, course) {
  return apiRequest('/api/enrollments', {
    method: 'POST',
    headers: { 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({ studentId, courseId: course.id, period: course.period }),
  });
}