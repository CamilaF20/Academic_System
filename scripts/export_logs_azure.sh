
#!/usr/bin/env python3
"""Exporta los logs de petición de Azure Container Apps (Log Analytics) a <root>/raw/*.jsonl.

Requiere `az login`. Ejemplo (desde la raíz del repo):
    python scripts/export_logs_azure.py --root analytics/datalake
Guarda la hora de la última exportación en <root>/.last_export_azure para no duplicar líneas.
Los logs tardan unos minutos en aparecer en Log Analytics; por eso se deja un margen de 5 min.
"""
import argparse, json, subprocess, sys
from collections import defaultdict
from datetime import datetime, timedelta, timezone
from pathlib import Path

QUERY_ROW_LIMIT = 30000        # tope de filas de Log Analytics por consulta
INGESTION_MARGIN = timedelta(minutes=5)


def az(*args):
    result = subprocess.run(["az", *args], capture_output=True, text=True)
    if result.returncode != 0:
        sys.exit(f"Falló: az {' '.join(args[:3])}...\n{result.stderr.strip()}")
    return result.stdout.strip()


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--root", default="analytics/datalake")
    ap.add_argument("--resource-group", default="rg-distribuidos-lab4-prod")
    ap.add_argument("--env", default="cae-distribuidos-lab4")
    ap.add_argument("--first-time-window", default="24h", help="ventana si es la primera exportación (p. ej. 24h)")
    a = ap.parse_args()

    root = Path(a.root)
    state = root / ".last_export_azure"
    until = datetime.now(timezone.utc) - INGESTION_MARGIN
    since = (datetime.fromisoformat(state.read_text().strip()) if state.exists()
             else until - timedelta(hours=int(a.first_time_window.rstrip("h"))))

    workspace = az("containerapp", "env", "show", "--name", a.env, "--resource-group", a.resource_group,
                   "--query", "properties.appLogsConfiguration.logAnalyticsConfiguration.customerId", "-o", "tsv")
    kql = (f"ContainerAppConsoleLogs_CL | where TimeGenerated > datetime({since:%Y-%m-%dT%H:%M:%SZ}) "
           f"and TimeGenerated <= datetime({until:%Y-%m-%dT%H:%M:%SZ}) and Log_s startswith '{{\"ts\"' "
           "| project TimeGenerated, ContainerAppName_s, Log_s | order by TimeGenerated asc")
    rows = json.loads(az("monitor", "log-analytics", "query", "--workspace", workspace,
                         "--analytics-query", kql, "-o", "json"))
    if len(rows) >= QUERY_ROW_LIMIT:
        print(f"⚠️  Se alcanzó el tope de {QUERY_ROW_LIMIT} filas: haz exportaciones más frecuentes.")

    by_app = defaultdict(list)
    for row in rows:
        by_app[row["ContainerAppName_s"]].append(row["Log_s"])
    (root / "raw").mkdir(parents=True, exist_ok=True)
    stamp = until.strftime("%Y%m%d-%H%M%S")
    for app, lines in by_app.items():
        (root / "raw" / f"{app}-{stamp}.jsonl").write_text("\n".join(lines) + "\n", encoding="utf-8")
        print(f"{app}: {len(lines)} líneas")
    if not rows:
        print("Sin líneas nuevas (¿ya usaste el sistema en Azure hace más de 5 minutos?).")
    state.write_text(until.isoformat())


if __name__ == "__main__":
    main()
