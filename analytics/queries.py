
#!/usr/bin/env python3
"""
Análisis de comportamiento y trazabilidad con DuckDB sobre el datalake.

  python queries.py                         # corre todas las consultas
  python queries.py --only q4               # una sola
  python queries.py --day 2026-11-18        # limita a un día (poda de carpetas)
  python queries.py --trace 3ba9f6c51f32d231   # recorrido de UNA petición por todos los módulos
  python queries.py --glob "s3://MI-BUCKET/year=*/month=*/day=*/service=*/*.parquet"   # leer del bucket

Para leer directamente de un bucket DuckDB necesita la extensión httpfs (y credenciales de su nube).
Si no, descargue el bucket con la CLI de su nube y consulte la copia local.
"""
import argparse, time
from pathlib import Path

import duckdb


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--root", default="datalake")
    ap.add_argument("--glob", help="ruta/patrón de los Parquet (por defecto, la copia local)")
    ap.add_argument("--only")
    ap.add_argument("--day", help="YYYY-MM-DD")
    ap.add_argument("--trace")
    a = ap.parse_args()
    con = duckdb.connect()
    con.execute("SET TimeZone='UTC'")
    g = a.glob or str(Path(a.root) / "lake" / "year=*" / "month=*" / "day=*" / "service=*" / "*.parquet")
    if g.startswith(("s3://", "gs://", "az://", "abfss://")):
        con.execute("INSTALL httpfs; LOAD httpfs;")
    where = ""
    if a.day:
        y, m, d = a.day.split("-")
        where = f"WHERE year='{y}' AND month='{m}' AND day='{d}'"
    src = f"(SELECT * FROM read_parquet('{g}', hive_partitioning=true, hive_types_autocast=false, filename=true) {where})"

    def run(title, sql):
        t = time.perf_counter()
        df = con.execute(sql).df()
        print(f"\n== {title}  ({(time.perf_counter() - t) * 1000:.0f} ms)")
        print(df.to_string(index=False) if len(df) else "(sin filas)")

    if a.trace:
        run(f"Traza {a.trace}", f"""
            SELECT ts, service, instance, method, route, status, latency_ms, error_type, request_body
            FROM {src} WHERE trace_id = '{a.trace}' ORDER BY ts, service""")
        return

    Q = {
        "q1": ("Rutas más usadas en el Gateway", f"""
            SELECT method, route, count(*) AS peticiones, count(DISTINCT user_hash) AS usuarios
            FROM {src} WHERE service='gateway' GROUP BY ALL ORDER BY peticiones DESC LIMIT 8"""),
        "q2": ("Tráfico por hora del día (hora UTC)", f"""
            SELECT hour(ts) AS hora_utc, count(*) AS peticiones
            FROM {src} WHERE service='gateway' GROUP BY 1 ORDER BY 1"""),
        "q3": ("Embudo: usuarios distintos que llegan a cada paso (login se cuenta en auth-service: el Gateway no conoce al usuario en rutas públicas)", f"""
            SELECT
              count(DISTINCT user_hash) FILTER (service='auth-service' AND route='/api/auth/login' AND status=200) AS paso1_login_ok,
              count(DISTINCT user_hash) FILTER (service='gateway' AND route='/api/subjects' AND status=200)   AS paso2_ve_materias,
              count(DISTINCT user_hash) FILTER (service='gateway' AND route='/api/students/{{id}}/detail') AS paso3_ve_detalle,
              count(DISTINCT user_hash) FILTER (service='gateway' AND route='/api/enrollments' AND status=201) AS paso4_inscribe
            FROM {src} WHERE service IN ('gateway', 'auth-service')"""),
        "q4": ("Latencia p50 / p95 por ruta (sin errores 5xx)", f"""
            SELECT route, count(*) AS n, round(quantile_cont(latency_ms,0.5)) AS p50_ms, round(quantile_cont(latency_ms,0.95)) AS p95_ms
            FROM {src} WHERE service='gateway' AND status<500 GROUP BY route ORDER BY n DESC"""),
        "q5": ("Errores 5xx por día, hora y servicio (¿hubo incidentes?)", f"""
            SELECT year||'-'||month||'-'||day AS fecha, hour(ts) AS hora_utc, service, count(*) AS errores
            FROM {src} WHERE status>=500 GROUP BY ALL ORDER BY errores DESC LIMIT 6"""),
        "q6": ("Aciertos de caché en /api/subjects", f"""
            SELECT year||'-'||month||'-'||day AS fecha, count(*) FILTER (cache='HIT') AS hit,
                   count(*) FILTER (cache='MISS') AS miss,
                   round(100.0*count(*) FILTER (cache='HIT')/count(*),1) AS hit_pct
            FROM {src} WHERE service='gateway' AND cache IS NOT NULL GROUP BY ALL ORDER BY 1"""),
        "q7": ("CONSISTENCIA · resultados de POST /api/enrollments por curso (¿último cupo?)", f"""
            SELECT curso_id, count(*) AS intentos,
                   count(*) FILTER (status=201) AS creadas,
                   count(*) FILTER (status=200) AS reintentos_idempotentes,
                   count(*) FILTER (status=409) AS conflicto_409,
                   count(*) FILTER (status=422) AS referencia_invalida_422,
                   count(*) FILTER (status=503) AS dependencia_caida_503
            FROM {src} WHERE service='enrollments-service' AND method='POST' AND route='/api/enrollments'
            GROUP BY curso_id ORDER BY conflicto_409 DESC LIMIT 5"""),
        "q8": ("CONSISTENCIA · ¿alguna clave de idempotencia con más de una inscripción creada? (debe dar 0)", f"""
            SELECT count(*) AS claves_duplicadas FROM (
              SELECT idempotency_key FROM {src}
              WHERE service='enrollments-service' AND status=201 AND idempotency_key IS NOT NULL
              GROUP BY 1 HAVING count(*) > 1)"""),
        "q9": ("Verificación de privacidad: cuerpos con contraseña, correo o token (debe dar 0)", f"""
            SELECT count(*) AS cuerpos_con_datos_sensibles FROM {src}
            WHERE request_body ILIKE '%password%' OR request_body ILIKE '%@%' OR request_body ILIKE '%eyJ%'"""),
    }
    for k, (title, sql) in Q.items():
        if a.only and a.only != k:
            continue
        run(f"{k.upper()} · {title}", sql)

    if not a.only:
        print("\n== Poda de carpetas (partition pruning)")
        tot = con.execute(f"SELECT count(DISTINCT filename) FROM {src}").fetchone()[0]
        t = time.perf_counter()
        n_all = con.execute(f"SELECT count(*) FROM {src} WHERE status>=500").fetchone()[0]
        t_all = (time.perf_counter() - t) * 1000
        full = f"(SELECT * FROM read_parquet('{g}', hive_partitioning=true, hive_types_autocast=false, filename=true))"
        t = time.perf_counter()
        n1, f1 = con.execute(f"""SELECT count(*), count(DISTINCT filename) FROM {full}
            WHERE year='2026' AND month='11' AND day='17' AND service='subjects-service' AND status>=500""").fetchone()
        t1 = (time.perf_counter() - t) * 1000
        print(f"Todo el datalake        : {n_all:>6,} errores 5xx | {tot} archivos | {t_all:.0f} ms")
        print(f"día 17 + materias       : {n1:>6,} errores 5xx | {f1} archivo(s) | {t1:.0f} ms")


if __name__ == "__main__":
    main()
