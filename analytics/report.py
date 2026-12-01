#!/usr/bin/env python3
"""Reporte por zona: archivos, tamaño total y tamaño medio por archivo (para ver el problema de archivos pequeños)."""
import argparse
from pathlib import Path


def stats(path, pat):
    fs = [f for f in Path(path).rglob(pat) if f.is_file()]
    return len(fs), sum(f.stat().st_size for f in fs)


def fmt(n):
    for u in ["B", "KB", "MB", "GB"]:
        if n < 1024 or u == "GB":
            return f"{n:,.1f} {u}"
        n /= 1024


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--root", default="datalake")
    a = ap.parse_args()
    r = Path(a.root)
    raw_n = raw_b = 0
    for z in ["raw", "processed"]:
        n, b = stats(r / z, "*.jsonl"); raw_n += n; raw_b += b
    pn, pb = stats(r / "lake", "*.parquet")
    qn, qb = stats(r / "quarantine", "*.jsonl")
    print(f"{'Zona':<24}{'Archivos':>10}{'Tamaño':>14}{'Medio/archivo':>16}")
    for name, n, b in [("raw+processed (JSONL)", raw_n, raw_b), ("lake (Parquet)", pn, pb), ("quarantine", qn, qb)]:
        print(f"{name:<24}{n:>10,}{fmt(b):>14}{fmt(b / n) if n else '-':>16}")
    if pb and raw_b:
        print(f"\nParquet ocupa {pb / raw_b:.0%} del JSONL original (≈ {raw_b / pb:.1f}× menos).")


if __name__ == "__main__":
    main()
