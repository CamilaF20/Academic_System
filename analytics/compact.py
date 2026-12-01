#!/usr/bin/env python3
"""
Compactación: une los archivos pequeños de cada carpeta year/month/day/service en uno solo (ordenado por ts).

Por defecto NO toca el día de hoy (todavía está recibiendo datos); use --include-today para forzarlo.
Seguridad: escribe a un temporal, verifica el conteo de filas y solo entonces borra los originales.
Después de compactar hay que volver a subir ese día al bucket con:  upload.py --prune
"""
import argparse, uuid
from datetime import datetime, timezone
from pathlib import Path

import pyarrow as pa
import pyarrow.parquet as pq


def part_date(d):
    p = {x.split("=")[0]: x.split("=")[1] for x in d.parts if "=" in x}
    return f'{p["year"]}-{p["month"]}-{p["day"]}'


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--root", default="datalake")
    ap.add_argument("--min-files", type=int, default=2)
    ap.add_argument("--today", default=datetime.now(timezone.utc).strftime("%Y-%m-%d"))
    ap.add_argument("--include-today", action="store_true")
    a = ap.parse_args()
    base = Path(a.root) / "lake"
    parts = sorted({p.parent for p in base.rglob("*.parquet")})
    before = after = merged = skipped = 0
    for d in parts:
        files = sorted(d.glob("*.parquet"))
        before += len(files)
        if len(files) < a.min_files:
            after += len(files); continue
        if not a.include_today and part_date(d.relative_to(base)) >= a.today:
            after += len(files); skipped += 1; continue
        tables = [pq.read_table(f) for f in files]
        expected = sum(t.num_rows for t in tables)
        table = pa.concat_tables(tables).sort_by("ts")
        tmp = d / f".tmp-{uuid.uuid4().hex[:6]}"
        pq.write_table(table, tmp, compression="zstd", row_group_size=100_000)
        if pq.read_metadata(tmp).num_rows != expected:
            tmp.unlink(); raise SystemExit(f"Conteo distinto en {d}: no se borra nada.")
        for f in files:
            f.unlink()
        tmp.rename(d / f"part-compact-{uuid.uuid4().hex[:6]}.parquet")
        after += 1; merged += 1
    print(f"Carpetas: {len(parts)} | compactadas: {merged} | omitidas (hoy): {skipped} | archivos {before} -> {after}")


if __name__ == "__main__":
    main()
