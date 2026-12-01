
#!/usr/bin/env python3
"""
Simulador de un semestre completo (Paso 7).

Escribe JSON Lines con el MISMO formato que el middleware real (una línea por módulo que
participa en la petición, todas con el mismo trace_id). NO escribe Parquet: el flujo es
simulador -> raw/*.jsonl -> collector.py -> Parquet -> compact.py -> upload.py.

  python generate_semestre.py --root datalake_sim --start 2026-02-01 --days 181 --students 3000 --seed 42
  python collector.py --root datalake_sim --chunk-rows 5000
  python compact.py   --root datalake_sim --today 2026-08-01
  python upload.py    --root datalake_sim --cloud azure --bucket logs-datalake --prefix simulado --prune

Todo es hipotético: ids sintéticos (sim-est-0001...), nunca datos reales. Hora de referencia del
comportamiento: Colombia (UTC-5); los timestamps se escriben en UTC.
Con la misma --seed y los mismos parámetros el resultado es idéntico.
"""
import argparse, json, math, random
from collections import Counter, defaultdict
from datetime import date, datetime, timedelta, timezone
from pathlib import Path

COLOMBIA_UTC_OFFSET_H = 5
ADMINS = 15
COURSES = 500
INACTIVE_COURSE_MOD = 53            # cursos con id múltiplo de 53 están INACTIVOS (422)
SUBJECTS = 120
POPULAR_COURSES = 60                 # los primeros cursos son los más pedidos y tienen más cupo
POPULAR_CAPACITY_FACTOR = 1.6
POPULARITY_EXPONENT = 0.6
REPLACEMENT_DRAWS = 20
TEACHERS = 80

# --- Calendario académico (días desde --start; el 1 de feb de 2026 es domingo) ---
PRE_END = 7                          # días 0-7: pre-inscripción (solo consultas)
WINDOW = range(8, 13)                # 5 días hábiles de inscripción (lun-vie)
ADDCANCEL = range(15, 29)            # adición y cancelación (2 semanas, empieza el inicio de clases)
MIDTERMS = list(range(63, 77)) + list(range(119, 133))
FINALS = range(161, 176)
# Distribución de estudiantes por día de inscripción: apertura, 3 días intermedios, último día
WINDOW_SHARE = [0.55, 0.07, 0.07, 0.06, 0.25]

P_REGULAR_DAY = 0.28                 # prob. de que un estudiante tenga una sesión en un día hábil normal
WEEKEND_FACTOR = 0.35
PHASE_ACTIVITY = {"midterms": 1.8, "finals": 2.2, "close": 0.8}
HOUR_WEIGHTS = [0.1, 0.05, 0.03, 0.03, 0.05, 0.2, 0.8, 2.5, 5.5, 7, 7.5, 6,
                4, 4.5, 7, 7.5, 6.5, 4.5, 3.5, 5, 5.5, 4, 2, 0.8]   # por hora local

REGULAR_ACTIONS = {"subjects_list": 25, "subject_detail": 15, "courses": 10, "detail": 30,
                   "pdf": 12, "photo": 1.5, "cancel": 1.0}
BASE_LATENCY_MS = {"login": 140, "subjects": 35, "subject_hit": 6, "student": 18, "course": 20,
                   "enrollment_write": 45, "enrollment_read": 30, "pdf": 60, "photo": 450,
                   "cancel": 40, "admin": 50}

ASSUMPTIONS = [
    ("Periodo", "6 meses consecutivos desde --start (por defecto 181 días)"),
    ("Población", "3000 estudiantes (sim-est-NNNN) + 15 administradores; docentes solo existen como dato de curso"),
    ("Catálogo", f"{COURSES} cursos (cupo 25-45; los {POPULAR_COURSES} más pedidos x{POPULAR_CAPACITY_FACTOR}; popularidad tipo Zipf exponente {POPULARITY_EXPONENT}), {SUBJECTS} materias; cursos con id múltiplo de {INACTIVE_COURSE_MOD} INACTIVOS"),
    ("Pre-inscripción", "días 0-7: solo consultas (8% de estudiantes por día)"),
    ("Ventana de inscripción", "5 días hábiles; 55% de estudiantes se inscribe el día de apertura (sesiones con decaimiento exponencial desde las 08:00, media 25 min), 25% el último día (concentrado de 18:00 a 23:59), 20% repartido"),
    ("Adición/cancelación", "2 semanas: quienes no lograron 3 cursos reintentan (30%/día); otros hacen cambios (4%/día)"),
    ("Semestre regular", f"prob. de sesión por estudiante y día hábil = {P_REGULAR_DAY}; fines de semana x{WEEKEND_FACTOR}"),
    ("Parciales / finales", "actividad x1.8 y x2.2; las descargas de PDF se triplican/duplican"),
    ("Mezcla de peticiones", f"sesión regular: login + acciones con pesos {REGULAR_ACTIONS}"),
    ("Caché del Gateway", "TTL 180 s: acierto 50-95% según la carga; un acierto no llega a subjects-service"),
    ("Picos", "latencia x(1+0.25*(carga-1)^0.9) con carga = sesiones del cuarto de hora / cuarto de hora más ocupado normal; 503 en inscripción si carga > 4"),
    ("Errores de negocio", "409 CupoAgotado si el curso no tiene cupo; 409 AlreadyEnrolled; 200 reintento con misma Idempotency-Key (3%); 422 curso inactivo"),
]


class Simulator:
    def __init__(self, args):
        self.args = args
        self.rng = random.Random(args.seed)
        self.root = Path(args.root)
        self.raw = self.root / "raw"
        self.period = args.period or f"{args.start.year}-{1 if args.start.month <= 6 else 2}"
        self.students = [f"sim-est-{i:04d}" for i in range(1, args.students + 1)]
        self.admins = [f"sim-admin-{i:02d}" for i in range(1, ADMINS + 1)]
        self.capacity = {c: int(self.rng.randint(25, 45) * (POPULAR_CAPACITY_FACTOR if c <= POPULAR_COURSES else 1.0))
                         for c in range(1, COURSES + 1)}
        self.seats_left = dict(self.capacity)
        self.popularity = [1.0 / (rank ** POPULARITY_EXPONENT) for rank in range(1, COURSES + 1)]
        self.enrolled = defaultdict(dict)        # student index -> {course_id: enrollment_id}
        self.next_enrollment_id = 1
        self.buffer = defaultdict(list)          # (fecha UTC, servicio) -> líneas
        self.stats = Counter()
        self.load = 1.0
        self.baseline_quarter = self._baseline_sessions_per_quarter_hour()

    # ------------------------------------------------------------------ utilidades
    def _baseline_sessions_per_quarter_hour(self):
        busiest_hour_share = max(HOUR_WEIGHTS) / sum(HOUR_WEIGHTS)
        return max(1.0, self.args.students * P_REGULAR_DAY * busiest_hour_share / 4)

    def trace_id(self):
        return "%016x" % self.rng.getrandbits(64)

    def idem_key(self):
        return "%032x" % self.rng.getrandbits(128)

    def latency(self, kind):
        base = BASE_LATENCY_MS[kind]
        multiplier = min(8.0, 1 + 0.25 * max(0.0, self.load - 1) ** 0.9)
        return max(1, int(base * self.rng.lognormvariate(0, 0.35) * multiplier))

    def emit(self, service, end_ms, trace, method, path, status, latency, user=None, role=None,
             query=None, idem=None, error=None, body=None, response=None):
        ts = datetime.fromtimestamp(end_ms / 1000, timezone.utc)
        row = {"ts": ts.strftime("%Y-%m-%dT%H:%M:%S.") + "%03dZ" % (end_ms % 1000),
               "service": service, "instance": self.instance(service), "trace_id": trace,
               "method": method, "path": path, "query": query, "status": status,
               "latency_ms": latency, "user_id": user, "role": role, "idempotency_key": idem,
               "error_type": error, "request_body": body}
        if response:
            row["response_body"] = response
        self.buffer[(ts.date(), service)].append(json.dumps(row, ensure_ascii=False))
        self.stats["rows"] += 1

    def instance(self, service):
        replicas = {"gateway": 2, "enrollments-service": 2}.get(service, 1)
        return f"{service.split('-')[0]}-{self.rng.randint(1, replicas)}"

    def flush(self):
        self.raw.mkdir(parents=True, exist_ok=True)
        for (day, service), lines in self.buffer.items():
            with open(self.raw / f"sim-{service}-{day:%Y%m%d}.jsonl", "a", encoding="utf-8") as fh:
                fh.write("\n".join(lines) + "\n")
        self.buffer.clear()

    def local_midnight_ms(self, day):
        utc = datetime(day.year, day.month, day.day, COLOMBIA_UTC_OFFSET_H, tzinfo=timezone.utc)
        return int(utc.timestamp() * 1000)

    # ------------------------------------------------------------------ peticiones (cada una = gateway + módulos)
    def call(self, t, trace, method, path, kind, user, role, modules, status=200, query=None,
             idem=None, error=None, body=None, gateway_response=None, auth_public=False):
        """modules: lista de (servicio, método, ruta, status, tipo_latencia, quién_la_hace). Corren en secuencia."""
        cursor = t
        for service, m_method, m_path, m_status, m_kind, caller in modules:
            lat = self.latency(m_kind)
            cursor += lat
            self.emit(service, cursor, trace, m_method, m_path, m_status, lat,
                      user=user if caller == "user" else None, role=role if caller == "user" else None,
                      idem=idem if service == "enrollments-service" and m_method == "POST" else None,
                      error=error if service == "enrollments-service" and m_method == "POST" else None,
                      body=body if caller == "user" else None)
        overhead = self.rng.randint(3, 8)
        total = cursor - t + overhead
        self.emit("gateway", t + total, trace, method, path, status, total,
                  user=None if auth_public else user, role=None if auth_public else role,
                  query=query, idem=idem, response=gateway_response)
        return total

    def login(self, t, user, role):
        trace = self.trace_id()
        failed = self.rng.random() < 0.03
        status = 401 if failed else 200
        lat = self.latency("login")
        self.emit("auth-service", t + lat, trace, "POST", "/api/auth/login", status, lat, user=user)
        total = lat + self.rng.randint(3, 8)
        self.emit("gateway", t + total, trace, "POST", "/api/auth/login", status, total)
        self.stats["login"] += 1
        return t + total, not failed

    def list_subjects(self, t, user, role, detail_id=None):
        trace = self.trace_id()
        path = f"/api/subjects/{detail_id}" if detail_id else "/api/subjects"
        query = None if detail_id else "page=0&size=20"
        hit = self.rng.random() < min(0.95, 0.5 + 0.1 * min(self.load, 5))
        if hit:
            total = self.latency("subject_hit")
            self.emit("gateway", t + total, trace, "GET", path, 200, total, user=user, role=role,
                      query=query, response={"cache": "HIT"})
            self.stats["cache_hit"] += 1
            return t + total
        modules = [("subjects-service", "GET", path, 200, "subjects", "user")]
        total = self.call(t, trace, "GET", path, "subjects", user, role, modules, query=query,
                          gateway_response={"cache": "MISS"})
        self.stats["cache_miss"] += 1
        return t + total

    def list_courses(self, t, user, role):
        trace = self.trace_id()
        modules = [("subjects-service", "GET", "/api/courses", 200, "course", "user")]
        return t + self.call(t, trace, "GET", "/api/courses", "course", user, role, modules,
                             query=f"period={self.period}")

    def student_detail(self, t, user, role, student_index):
        trace = self.trace_id()
        sid = student_index + 1
        enrolled = list(self.enrolled[student_index])[:4]
        modules = [("students-service", "GET", f"/api/students/{sid}", 200, "student", "bff"),
                   ("enrollments-service", "GET", "/api/enrollments", 200, "enrollment_read", "bff")]
        for course_id in enrolled:
            modules.append(("subjects-service", "GET", f"/api/courses/{course_id}", 200, "course", "bff"))
        return t + self.call(t, trace, "GET", f"/api/students/{sid}/detail", "student", user, role,
                             modules)

    def enroll(self, t, user, role, student_index, course_id):
        """Un intento de inscripción. Devuelve (nuevo t, resultado)."""
        trace, key = self.trace_id(), self.idem_key()
        sid = student_index + 1
        body = {"studentId": sid, "courseId": course_id, "period": self.period}
        if course_id % INACTIVE_COURSE_MOD == 0:
            status, error, outcome = 422, "CourseInactive", "inactive"
        elif course_id in self.enrolled[student_index]:
            status, error, outcome = 409, "AlreadyEnrolled", "already"
        elif self.load > 4 and self.rng.random() < min(0.08, 0.002 * (self.load - 4)):
            status, error, outcome = 503, "DependencyUnavailable", "unavailable"
        elif self.seats_left[course_id] <= 0:
            status, error, outcome = 409, "CupoAgotado", "full"
        else:
            status, error, outcome = 201, None, "created"
            self.seats_left[course_id] -= 1
            self.enrolled[student_index][course_id] = self.next_enrollment_id
            self.next_enrollment_id += 1
        validators = [("students-service", "GET", f"/api/students/{sid}", 200, "student", "internal"),
                      ("subjects-service", "GET", f"/api/courses/{course_id}", 200, "course", "internal")]
        if outcome == "unavailable":
            validators = [("students-service", "GET", f"/api/students/{sid}", 503, "student", "internal")] * 2
        modules = validators + [("enrollments-service", "POST", "/api/enrollments", status,
                                 "enrollment_write", "user")]
        total = self.call(t, trace, "POST", "/api/enrollments", "enrollment_write", user, role, modules,
                          status=status, idem=key, error=error, body=body)
        self.stats[f"enroll_{outcome}"] += 1
        t += total
        if outcome == "created" and self.rng.random() < 0.03:   # doble clic: misma clave -> 200
            self.replay(t + 800, user, role, trace_body=body, key=key)
        return t, outcome

    def replay(self, t, user, role, trace_body, key):
        trace = self.trace_id()
        modules = [("enrollments-service", "POST", "/api/enrollments", 200, "enrollment_write", "user")]
        self.call(t, trace, "POST", "/api/enrollments", "enrollment_write", user, role, modules,
                  status=200, idem=key, body=trace_body)
        self.stats["enroll_replay"] += 1

    def cancel(self, t, user, role, student_index):
        if not self.enrolled[student_index]:
            return t
        course_id, enrollment_id = self.enrolled[student_index].popitem()
        self.seats_left[course_id] += 1
        trace = self.trace_id()
        path = f"/api/enrollments/{enrollment_id}"
        modules = [("enrollments-service", "DELETE", path, 204, "cancel", "user")]
        self.stats["cancel"] += 1
        return t + self.call(t, trace, "DELETE", path, "cancel", user, role, modules, status=204)

    def pdf_download(self, t, user, role):
        trace = self.trace_id()
        path = f"/api/subjects/{self.rng.randint(1, SUBJECTS)}/pdf-url"
        modules = [("subjects-service", "GET", path, 200, "pdf", "user")]
        return t + self.call(t, trace, "GET", path, "pdf", user, role, modules)

    def photo_upload(self, t, user, role, student_index):
        trace = self.trace_id()
        path = f"/api/students/{student_index + 1}/photo"
        modules = [("students-service", "POST", path, 200, "photo", "user")]
        return t + self.call(t, trace, "POST", path, "photo", user, role, modules, body="<no-json>")

    # ------------------------------------------------------------------ sesiones
    def pick_courses(self, k):
        picks = set()
        while len(picks) < k:
            picks.add(self.rng.choices(range(1, COURSES + 1), weights=self.popularity)[0])
        return list(picks)

    def pick_replacement(self):
        """Quien encuentra un curso lleno busca otro; casi siempre uno que aún tenga cupo."""
        for _ in range(REPLACEMENT_DRAWS):
            course_id = self.pick_courses(1)[0]
            if self.seats_left[course_id] > 0:
                return course_id
        return course_id

    def think(self, fast):
        return int(self.rng.uniform(2, 12) * 1000) if fast else int(self.rng.uniform(5, 60) * 1000)

    def enroll_session(self, t, student_index, wants):
        user, role = self.students[student_index], "ESTUDIANTE"
        t, ok = self.login(t, user, role)
        if not ok:
            return
        t = self.list_subjects(t + self.think(True), user, role)
        t = self.list_courses(t + self.think(True), user, role)
        attempts = self.pick_courses(wants)
        extra = 2
        while attempts:
            t, outcome = self.enroll(t + self.think(True), user, role, student_index, attempts.pop(0))
            if outcome == "full" and extra > 0:
                extra -= 1
                attempts.append(self.pick_replacement())
        self.student_detail(t + self.think(True), user, role, student_index)

    def regular_session(self, t, student_index, phase):
        user, role = self.students[student_index], "ESTUDIANTE"
        t, ok = self.login(t, user, role)
        if not ok:
            return
        weights = dict(REGULAR_ACTIONS)
        if phase == "midterms":
            weights["pdf"] *= 3
        if phase == "finals":
            weights["pdf"] *= 2
        if phase in ("midterms", "finals"):
            weights["detail"] *= 1.5
        if phase != "addcancel":
            weights["cancel"] = 0.2
        for _ in range(1 + int(self.rng.expovariate(1 / 2.5))):
            action = self.rng.choices(list(weights), weights=list(weights.values()))[0]
            t += self.think(False)
            if action == "subjects_list":
                t = self.list_subjects(t, user, role)
            elif action == "subject_detail":
                t = self.list_subjects(t, user, role, detail_id=self.rng.randint(1, SUBJECTS))
            elif action == "courses":
                t = self.list_courses(t, user, role)
            elif action == "detail":
                t = self.student_detail(t, user, role, student_index)
            elif action == "pdf":
                t = self.pdf_download(t, user, role)
            elif action == "photo":
                t = self.photo_upload(t, user, role, student_index)
            else:
                t = self.cancel(t, user, role, student_index)

    def addcancel_session(self, t, student_index):
        user, role = self.students[student_index], "ESTUDIANTE"
        t, ok = self.login(t, user, role)
        if not ok:
            return
        t = self.list_courses(t + self.think(True), user, role)
        for course_id in self.pick_courses(self.rng.randint(1, 2)):
            t, _ = self.enroll(t + self.think(True), user, role, student_index, course_id)
        self.student_detail(t + self.think(True), user, role, student_index)

    def admin_session(self, t, admin_index):
        user, role = self.admins[admin_index], "ADMIN"
        t, ok = self.login(t, user, role)
        if not ok:
            return
        trace = self.trace_id()
        modules = [("students-service", "GET", "/api/students", 200, "admin", "user")]
        t += self.call(t + self.think(False), trace, "GET", "/api/students", "admin", user, role,
                       modules, query="page=0&size=20")
        if self.rng.random() < 0.3:
            course_id = self.rng.randint(1, COURSES)
            trace = self.trace_id()
            body = {"capacity": self.capacity[course_id], "period": self.period}
            modules = [("subjects-service", "PUT", f"/api/courses/{course_id}", 200, "admin", "user")]
            self.call(t + self.think(False), trace, "PUT", f"/api/courses/{course_id}", "admin",
                      user, role, modules, body=body)

    # ------------------------------------------------------------------ calendario
    def phase_of(self, day_index, day):
        if day_index <= PRE_END:
            return "pre"
        if day_index in WINDOW:
            return "window"
        if day_index in ADDCANCEL:
            return "addcancel"
        if day_index in MIDTERMS:
            return "midterms"
        if day_index in FINALS:
            return "finals"
        if day_index > max(FINALS):
            return "close"
        return "regular"

    def business_offset_ms(self):
        hour = self.rng.choices(range(24), weights=HOUR_WEIGHTS)[0]
        return int((hour * 3600 + self.rng.uniform(0, 3600)) * 1000)

    def window_offset_ms(self, window_day):
        minutes_per_day = 24 * 60
        if window_day == 0 and self.rng.random() < 0.95:      # apertura: 08:00 + decaimiento exponencial
            return int((8 * 60 + min(self.rng.expovariate(1 / 25), 300)) * 60 * 1000)
        if window_day == len(WINDOW) - 1 and self.rng.random() < 0.7:   # repunte antes del cierre
            return int((minutes_per_day - 1 - min(self.rng.expovariate(1 / 60), 360)) * 60 * 1000)
        return self.business_offset_ms()

    def plan_day(self, day_index, day, phase):
        """Devuelve [(inicio_ms_local, tipo, índice)] de las sesiones del día."""
        plan, rng = [], self.rng
        weekend = day.weekday() >= 5
        if phase == "window":
            window_day = day_index - WINDOW[0]
            for i in self.window_students[window_day]:
                plan.append((self.window_offset_ms(window_day), "enroll", i))
            plan += self.background_sessions(0.10, weekend, "regular")
        elif phase == "pre":
            plan += self.background_sessions(0.08, weekend, "regular")
        elif phase == "addcancel":
            for i in self.needs_more:
                if rng.random() < 0.30:
                    plan.append((self.business_offset_ms(), "addcancel", i))
            plan += self.background_sessions(0.04, weekend, "addcancel")
            plan += self.background_sessions(P_REGULAR_DAY * 0.6, weekend, "regular")
        else:
            plan += self.background_sessions(P_REGULAR_DAY * PHASE_ACTIVITY.get(phase, 1.0), weekend, phase)
        if not weekend:
            factor = 1.0 if phase in ("window", "addcancel") else 0.5
            plan += [(self.business_offset_ms(), "admin", i) for i in range(ADMINS) if rng.random() < factor]
        return plan

    def background_sessions(self, probability, weekend, kind):
        probability *= WEEKEND_FACTOR if weekend else 1.0
        return [(self.business_offset_ms(), kind, i) for i in range(len(self.students))
                if self.rng.random() < probability]

    def assign_window_days(self):
        days = [[] for _ in WINDOW]
        for i in range(len(self.students)):
            days[self.rng.choices(range(len(WINDOW)), weights=WINDOW_SHARE)[0]].append(i)
        return days

    def run(self):
        for old in self.raw.glob("sim-*.jsonl") if self.raw.exists() else []:
            old.unlink()
        self.window_students = self.assign_window_days()
        self.needs_more = []
        for day_index in range(self.args.days):
            day = self.args.start + timedelta(days=day_index)
            phase = self.phase_of(day_index, day)
            plan = self.plan_day(day_index, day, phase)
            quarter_counts = Counter(offset // 900000 for offset, _, _ in plan)
            midnight = self.local_midnight_ms(day)
            for offset, kind, index in sorted(plan):
                self.load = quarter_counts[offset // 900000] / self.baseline_quarter
                start = midnight + offset
                if kind == "enroll":
                    self.enroll_session(start, index, self.rng.choice([4, 5, 5, 6]))
                    if len(self.enrolled[index]) < 3:
                        self.needs_more.append(index)
                elif kind == "addcancel":
                    self.addcancel_session(start, index)
                elif kind == "admin":
                    self.admin_session(start, index)
                else:
                    self.regular_session(start, index, kind)
                self.stats["sessions"] += 1
            self.flush()
            if day_index % 30 == 0:
                print(f"  día {day_index:3d} {day} fase={phase:9s} sesiones={len(plan):5d} filas={self.stats['rows']:,}")
        self.write_assumptions()
        self.print_summary()

    def write_assumptions(self):
        lines = ["# Supuestos de la simulación (datos SIMULADOS)", "",
                 f"Semilla: {self.args.seed} · inicio: {self.args.start} · días: {self.args.days} · "
                 f"estudiantes: {self.args.students} · periodo: {self.period}", "",
                 "| Supuesto | Valor |", "|---|---|"]
        lines += [f"| {k} | {v} |" for k, v in ASSUMPTIONS]
        self.root.mkdir(parents=True, exist_ok=True)
        (self.root / "supuestos_simulacion.md").write_text("\n".join(lines) + "\n", encoding="utf-8")

    def print_summary(self):
        s = self.stats
        print(f"\nFilas JSONL: {s['rows']:,} · sesiones: {s['sessions']:,}")
        print(f"Inscripciones: {s['enroll_created']:,} creadas · {s['enroll_full']:,} CupoAgotado · "
              f"{s['enroll_unavailable']:,} 503 · {s['enroll_replay']:,} reintentos idempotentes · "
              f"{s['enroll_already']:,} ya inscrito · {s['enroll_inactive']:,} curso inactivo")
        print(f"Caché gateway: {s['cache_hit']:,} HIT / {s['cache_miss']:,} MISS")
        print(f"Cupos usados: {sum(self.capacity.values()) - sum(self.seats_left.values()):,} de {sum(self.capacity.values()):,}")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--root", default="datalake_sim")
    ap.add_argument("--start", type=date.fromisoformat, default=date(2026, 2, 1))
    ap.add_argument("--days", type=int, default=181)
    ap.add_argument("--students", type=int, default=3000)
    ap.add_argument("--period", default=None, help="por defecto 'AAAA-1' o 'AAAA-2' según el mes de inicio")
    ap.add_argument("--seed", type=int, default=42)
    Simulator(ap.parse_args()).run()


if __name__ == "__main__":
    main()
