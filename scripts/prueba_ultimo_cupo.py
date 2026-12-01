#!/usr/bin/env python3
"""Prueba del último cupo: N estudiantes se inscriben a la vez en un curso con 1 cupo.

Resultado esperado: 1 respuesta 201, el resto 409, y el cupo restante en 0 (nunca negativo).

Uso (contra la nube o contra docker compose local):
    python3 scripts/prueba_ultimo_cupo.py --gateway https://api-gateway.<dominio>.azurecontainerapps.io

Requisitos: el usuario admin debe poder crear cursos y deben existir al menos
`--requests` estudiantes activos con ids consecutivos desde `--first-student-id`.
Solo usa la librería estándar de Python.
"""
import argparse
import json
import threading
import uuid
from collections import Counter
from urllib import error, request

DEFAULT_ADMIN_EMAIL = "admin@uptc.edu.co"
DEFAULT_ADMIN_PASSWORD = "Admin123*"
SINGLE_SEAT_CAPACITY = 1
REQUEST_TIMEOUT_SECONDS = 30
EXPECTED_CREATED = 1


def call_api(method, url, token=None, body=None, extra_headers=None):
    """Sends one JSON request and returns (status_code, parsed_json_or_None)."""
    headers = {"Content-Type": "application/json", **(extra_headers or {})}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = json.dumps(body).encode() if body is not None else None
    http_request = request.Request(url, data=data, headers=headers, method=method)
    try:
        with request.urlopen(http_request, timeout=REQUEST_TIMEOUT_SECONDS) as response:
            return response.status, json.loads(response.read() or "null")
    except error.HTTPError as http_error:
        return http_error.code, None
    except error.URLError:
        return 0, None


def login(gateway, email, password):
    status, body = call_api("POST", f"{gateway}/api/auth/login", body={"username": email, "password": password})
    if status != 200:
        raise SystemExit(f"Login falló con estado {status}")
    return body["token"]


def create_single_seat_course(gateway, token, subject_id, teacher_id, period):
    payload = {
        "subjectId": subject_id,
        "teacherId": teacher_id,
        "schedule": "Prueba último cupo",
        "period": period,
        "capacity": SINGLE_SEAT_CAPACITY,
    }
    status, body = call_api("POST", f"{gateway}/api/courses", token, payload)
    if status != 201:
        raise SystemExit(f"No se pudo crear el curso de prueba (estado {status})")
    return body["id"]


def enroll_concurrently(gateway, token, course_id, period, student_ids):
    """Fires one enrollment per student at the same instant and returns the status codes."""
    start_line = threading.Barrier(len(student_ids))
    statuses = []
    lock = threading.Lock()

    def enroll(student_id):
        payload = {"studentId": student_id, "courseId": course_id, "period": period}
        headers = {"Idempotency-Key": str(uuid.uuid4())}
        start_line.wait()
        status, _ = call_api("POST", f"{gateway}/api/enrollments", token, payload, headers)
        with lock:
            statuses.append(status)

    threads = [threading.Thread(target=enroll, args=(student_id,)) for student_id in student_ids]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    return statuses


def read_seats_left(gateway, token, course_id):
    _, body = call_api("GET", f"{gateway}/api/enrollments/courses/{course_id}/seats", token)
    return body["seatsLeft"]


def parse_arguments():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--gateway", required=True, help="URL base del API Gateway, sin barra final")
    parser.add_argument("--requests", type=int, default=20, help="solicitudes simultáneas (default: 20)")
    parser.add_argument("--first-student-id", type=int, default=1, help="id del primer estudiante (default: 1)")
    parser.add_argument("--subject-id", type=int, default=1, help="materia del curso de prueba (default: 1)")
    parser.add_argument("--teacher-id", type=int, default=1, help="docente del curso de prueba (default: 1)")
    parser.add_argument("--period", default="2026-2", help="periodo del curso de prueba (default: 2026-2)")
    parser.add_argument("--email", default=DEFAULT_ADMIN_EMAIL)
    parser.add_argument("--password", default=DEFAULT_ADMIN_PASSWORD)
    return parser.parse_args()


def main():
    arguments = parse_arguments()
    gateway = arguments.gateway.rstrip("/")
    token = login(gateway, arguments.email, arguments.password)

    course_id = create_single_seat_course(gateway, token, arguments.subject_id, arguments.teacher_id, arguments.period)
    student_ids = range(arguments.first_student_id, arguments.first_student_id + arguments.requests)
    statuses = enroll_concurrently(gateway, token, course_id, arguments.period, student_ids)
    seats_left = read_seats_left(gateway, token, course_id)

    summary = Counter(statuses)
    created = summary.get(201, 0)
    conflicts = summary.get(409, 0)
    print(f"Curso {course_id} con {SINGLE_SEAT_CAPACITY} cupo | respuestas: {dict(summary)} | cupo restante: {seats_left}")

    passed = created == EXPECTED_CREATED and conflicts == arguments.requests - EXPECTED_CREATED and seats_left == 0
    print("RESULTADO:", "OK" if passed else "FALLÓ")
    raise SystemExit(0 if passed else 1)


if __name__ == "__main__":
    main()

