import React, { useEffect, useState } from 'react';
import { Loader2, PlusCircle } from 'lucide-react';
import { createEnrollment, fetchActiveCourses } from '../api/enrollments';

const SERVICE_UNAVAILABLE_STATUS = 503;
const SERVICE_UNAVAILABLE_MESSAGE =
  'Un servicio necesario no responde en este momento. Intenta de nuevo en unos segundos.';

function describeFailure(error) {
  return error.status === SERVICE_UNAVAILABLE_STATUS ? SERVICE_UNAVAILABLE_MESSAGE : error.message;
}

/** Lets a student (or an admin on their behalf) enroll in one active course. */
export default function EnrollmentForm({ studentId, onEnrolled }) {
  const [courses, setCourses] = useState([]);
  const [selectedCourseId, setSelectedCourseId] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [feedback, setFeedback] = useState(null);

  useEffect(() => {
    fetchActiveCourses()
      .then(setCourses)
      .catch((error) => setFeedback({ isError: true, message: describeFailure(error) }));
  }, []);

  const handleSubmit = async (event) => {
    event.preventDefault();
    const course = courses.find((candidate) => String(candidate.id) === selectedCourseId);
    if (!course) return;

    setSubmitting(true);
    setFeedback(null);
    try {
      await createEnrollment(studentId, course);
      setFeedback({ isError: false, message: `Inscripción al curso #${course.id} registrada.` });
      onEnrolled?.();
    } catch (error) {
      setFeedback({ isError: true, message: describeFailure(error) });
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <form onSubmit={handleSubmit} className="p-4 rounded-xl bg-slate-900 border border-slate-800 space-y-3">
      <div className="flex flex-col sm:flex-row gap-3">
        <select
          value={selectedCourseId}
          onChange={(event) => setSelectedCourseId(event.target.value)}
          disabled={submitting}
          className="flex-1 bg-slate-950 border border-slate-800 rounded-lg px-3 py-2 text-xs text-slate-200"
        >
          <option value="">Selecciona un curso para inscribirte</option>
          {courses.map((course) => (
            <option key={course.id} value={course.id}>
              Curso #{course.id} · {course.period} · {course.schedule} · cupo {course.capacity}
            </option>
          ))}
        </select>

        <button
          type="submit"
          disabled={submitting || !selectedCourseId}
          className="inline-flex items-center justify-center gap-2 px-4 py-2 rounded-lg bg-emerald-500 text-slate-950 text-xs font-bold disabled:opacity-50 disabled:cursor-not-allowed cursor-pointer"
        >
          {submitting ? <Loader2 className="h-4 w-4 animate-spin" /> : <PlusCircle className="h-4 w-4" />}
          <span>{submitting ? 'Inscribiendo...' : 'Inscribir'}</span>
        </button>
      </div>

      {feedback && (
        <p className={`text-xs ${feedback.isError ? 'text-rose-400' : 'text-emerald-400'}`}>{feedback.message}</p>
      )}
    </form>
  );
}
