#!/usr/bin/env python3
"""
Recolector: JSON Lines (lo que escriben sus módulos) -> Parquet particionado por año/mes/día/servicio.

  <root>/raw/*.jsonl                                          entrada (stdout de los contenedores)
  <root>/lake/year=YYYY/month=MM/day=DD/service=X/part-*.parquet   salida: ESTO es el datalake
  <root>/quarantine/date=<hoy>/<lote>.jsonl                   registros inválidos
  <root>/processed/*.jsonl                                    solo con --keep-processed (práctica)

Por cada petición:
  1. Valida campos obligatorios y tipos (si falla -> cuarentena con el motivo).
  2. Pseudonimiza user_id -> user_hash (SHA-256 con sal). El id original NO se guarda.
  3. Aplica la política de redacción (redaction_policy.json) al cuerpo de la petición:
     solo campos permitidos por endpoint, nunca contraseñas/tokens/correos, límite de tamaño,
     y los cuerpos binarios no se guardan.
  4. Normaliza la ruta (/api/estudiantes/275/detalle -> /api/estudiantes/{id}/detalle) para poder agrupar.
  5. Extrae estudiante_id y curso_id para consultar sin parsear JSON.
"""
import argparse, hashlib, json, os, re, shutil, uuid
from datetime import datetime, timezone
from pathlib import Path

import pyarrow as pa
import pyarrow.dataset as ds

SALT = os.environ.get("LOG_SALT", "sal-de-demo-cambiar")  # en producción: gestor de secretos
REQUIRED = ["ts", "service", "trace_id", "method", "path", "status"]
SENSITIVE_RE = re.compile(
    r'("(?:password|contrasena|clave|token|authorization|access_token|refresh_token|documento|cedula|correo|email|telefono)"\s*:\s*)"[^"]*"?',
    re.I)
MAIL_RE = re.compile(r"[\w.+-]+@[\w-]+\.[\w.-]+")
JWT_RE = re.compile(r"eyJ[\w-]+\.[\w-]+(\.[\w-]*)?")
ID_SEG = re.compile(r"(?<=/)(\d+|[0-9a-f]{12,})(?=/|$)")

PART = [("year", pa.string()), ("month", pa.string()), ("day", pa.string()), ("service", pa.string())]
DATA = [
    ("ts", pa.timestamp("ms", tz="UTC")), ("trace_id", pa.string()), ("instance", pa.string()),
    ("method", pa.string()), ("route", pa.string()), ("path", pa.string()), ("query", pa.string()),
    ("status", pa.int16()), ("latency_ms", pa.int32()), ("user_hash", pa.string()), ("role", pa.string()),
    ("idempotency_key", pa.string()), ("estudiante_id", pa.int64()), ("curso_id", pa.int64()),
    ("error_type", pa.string()), ("cache", pa.string()),
    ("body_kind", pa.string()), ("body_truncated", pa.bool_()), ("request_body", pa.string()),
]
SCHEMA = pa.schema(PART + DATA)


def scrub_line(line):
    """Limpia una línea cruda (p. ej. JSON roto) antes de guardarla en cuarentena."""
    line = SENSITIVE_RE.sub(r'\1"<redactado>"', line)
    return JWT_RE.sub("<token>", MAIL_RE.sub("<correo>", line))[:2000]


def h(value):
    return hashlib.sha256(f"{SALT}:{value}".encode()).hexdigest()[:12]


def route_of(path):
    return ID_SEG.sub("{id}", path)


def scrub(obj, banned):
    """Elimina, a cualquier profundidad, las claves prohibidas."""
    if isinstance(obj, dict):
        return {k: scrub(v, banned) for k, v in obj.items() if k.lower() not in banned}
    if isinstance(obj, list):
        return [scrub(v, banned) for v in obj]
    return obj


def to_int(x):
    try:
        return int(x)
    except (TypeError, ValueError):
        return None


def build_body(rec, route, policy):
    """Devuelve (body_kind, body_truncated, request_body_str)."""
    body = rec.get("request_body")
    if body is None:
        return "none", False, None
    if not isinstance(body, dict):
        return "binary", False, None                      # multipart / texto no JSON: no se guarda
    banned = {k.lower() for k in policy["campos_prohibidos_siempre"]}
    allowed = policy["permitidos"].get(f'{rec["method"]} {route}', [])
    kept = {k: v for k, v in body.items() if k in allowed and k.lower() not in banned}
    kept = scrub(kept, banned)
    for k in policy.get("pseudonimizar_campos", []):
        if k in kept:
            kept[k] = h(kept[k])
    if not kept:
        return "none", False, None
    s = json.dumps(kept, ensure_ascii=False, sort_keys=True)
    lim = policy["max_body_chars"]
    return "json", len(s) > lim, s[:lim]


def transform(line, policy):
    try:
        rec = json.loads(line)
    except json.JSONDecodeError:
        return None, "json_invalido"
    for k in REQUIRED:
        if rec.get(k) in (None, ""):
            return None, f"falta_{k}"
    try:
        ts = datetime.fromisoformat(rec["ts"].replace("Z", "+00:00")).astimezone(timezone.utc)
        status = int(rec["status"])
        latency = to_int(rec.get("latency_ms"))
    except (ValueError, TypeError, AttributeError):
        return None, "tipo_invalido"
    if not 100 <= status <= 599:
        return None, "status_invalido"
    path = rec["path"]
    route = route_of(path)
    body_raw = rec.get("request_body") if isinstance(rec.get("request_body"), dict) else {}
    est = to_int(body_raw.get("studentId"))
    cur = to_int(body_raw.get("courseId"))
    m = re.search(r"/students/(\d+)", path)
    est = est if est is not None else (to_int(m.group(1)) if m else None)
    m = re.search(r"/courses/(\d+)", path)
    cur = cur if cur is not None else (to_int(m.group(1)) if m else None)
    q = rec.get("query") or ""
    if est is None and (m := re.search(r"studentId=(\d+)", q)):
        est = to_int(m.group(1))
    kind, trunc, body = build_body(rec, route, policy)
    resp = rec.get("response_body") if isinstance(rec.get("response_body"), dict) else {}
    uid = rec.get("user_id")
    return {
        "year": ts.strftime("%Y"), "month": ts.strftime("%m"), "day": ts.strftime("%d"), "service": rec["service"],
        "ts": ts, "trace_id": rec["trace_id"], "instance": rec.get("instance"), "method": rec["method"],
        "route": route, "path": path, "query": rec.get("query"), "status": status, "latency_ms": latency,
        "user_hash": h(uid) if uid is not None else None, "role": rec.get("role"),
        "idempotency_key": rec.get("idempotency_key"), "estudiante_id": est, "curso_id": cur,
        "error_type": rec.get("error_type"), "cache": resp.get("cache"),
        "body_kind": kind, "body_truncated": trunc, "request_body": body,
    }, None


def write_chunk(rows, lake, batch, n):
    table = pa.Table.from_pylist(rows, schema=SCHEMA)
    fmt = ds.ParquetFileFormat()
    ds.write_dataset(
        table, base_dir=str(lake), format=fmt,
        partitioning=ds.partitioning(pa.schema(PART), flavor="hive"),
        basename_template=f"part-{batch}-{n:04d}-{{i}}.parquet",
        existing_data_behavior="overwrite_or_ignore",
        file_options=fmt.make_write_options(compression="zstd"),
    )


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--root", default="datalake")
    ap.add_argument("--policy", default=str(Path(__file__).with_name("redaction_policy.json")))
    ap.add_argument("--chunk-rows", type=int, default=2000, help="filas por micro-lote")
    ap.add_argument("--keep-processed", action="store_true",
                    help="conservar el RAW ya procesado en processed/. SOLO para practicar con datos sintéticos: "
                         "el RAW trae cuerpos sin limpiar (contraseñas, correos) y nunca debe subirse ni conservarse")
    a = ap.parse_args()
    policy = json.load(open(a.policy, encoding="utf-8"))
    root = Path(a.root)
    raw, done, lake = root / "raw", root / "processed", root / "lake"
    files = sorted(raw.glob("*.jsonl"))
    if not files:
        print("No hay archivos nuevos en raw/. Nada que hacer.")
        return
    batch = uuid.uuid4().hex[:8]
    ok = bad = chunks = 0
    reasons, quarantine, buf = {}, [], []
    for f in files:
        with open(f, encoding="utf-8") as fh:
            for line in fh:
                row, why = transform(line, policy)
                if row is None:
                    bad += 1
                    reasons[why] = reasons.get(why, 0) + 1
                    quarantine.append({"motivo": why, "archivo": f.name, "linea": scrub_line(line.rstrip("\n"))})
                    continue
                buf.append(row); ok += 1
                if len(buf) >= a.chunk_rows:
                    chunks += 1; write_chunk(buf, lake, batch, chunks); buf = []
    if buf:
        chunks += 1; write_chunk(buf, lake, batch, chunks)
    if quarantine:
        q = root / "quarantine" / f"date={datetime.now(timezone.utc):%Y-%m-%d}"
        q.mkdir(parents=True, exist_ok=True)
        with open(q / f"{batch}.jsonl", "w", encoding="utf-8") as fh:
            for item in quarantine:
                fh.write(json.dumps(item, ensure_ascii=False) + "\n")
    if a.keep_processed:
        done.mkdir(parents=True, exist_ok=True)
    for f in files:
        if a.keep_processed:
            shutil.move(str(f), str(done / f.name))
        else:
            f.unlink()          # el RAW trae datos sin limpiar: se elimina tras procesarlo
    print(f"Lote {batch}: {ok:,} filas válidas, {bad:,} en cuarentena, {chunks} micro-lotes.")
    if reasons:
        print("Motivos de cuarentena:", reasons)


if __name__ == "__main__":
    main()
