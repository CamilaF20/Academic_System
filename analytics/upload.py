#!/usr/bin/env python3
"""
Sincroniza la carpeta local  <root>/lake  con el bucket de SU nube (mismo árbol year=/month=/day=/service=).

  python upload.py --cloud aws    --bucket logs-datalake
  python upload.py --cloud azure  --bucket logs-datalake            # 'bucket' = contenedor
  python upload.py --cloud gcp    --bucket logs-datalake
  python upload.py --cloud ibm    --bucket logs-datalake
  python upload.py --cloud local  --bucket /ruta/carpeta            # para practicar sin nube

Opciones útiles:
  --dry-run   muestra qué haría, sin subir ni borrar
  --prune     borra del bucket lo que ya no existe en local (necesario tras compactar)
  --prefix    prefijo dentro del bucket (por defecto: raíz)

Credenciales (variables de entorno; NUNCA en el código ni en Git):
  aws    : las normales de AWS (AWS_ACCESS_KEY_ID / AWS_SECRET_ACCESS_KEY / AWS_DEFAULT_REGION, o rol de la instancia)
  azure  : AZURE_STORAGE_CONNECTION_STRING
  gcp    : GOOGLE_APPLICATION_CREDENTIALS (archivo JSON de la cuenta de servicio) o la identidad del servicio
  ibm    : IBM_COS_ENDPOINT, IBM_COS_API_KEY, IBM_COS_INSTANCE_ID
"""
import argparse, os, shutil
from pathlib import Path


class Local:
    def __init__(self, bucket, prefix):
        self.base = Path(bucket); self.prefix = prefix

    def _p(self, key):
        return self.base / key

    def list(self):
        out = {}
        for f in self.base.rglob("*"):
            if f.is_file():
                k = f.relative_to(self.base).as_posix()
                if k.startswith(self.prefix):
                    out[k] = f.stat().st_size
        return out

    def put(self, path, key):
        self._p(key).parent.mkdir(parents=True, exist_ok=True); shutil.copy2(path, self._p(key))

    def delete(self, key):
        self._p(key).unlink()


class AWS:
    def __init__(self, bucket, prefix):
        import boto3
        self.s3 = boto3.client("s3"); self.b = bucket; self.prefix = prefix

    def list(self):
        out = {}
        for page in self.s3.get_paginator("list_objects_v2").paginate(Bucket=self.b, Prefix=self.prefix):
            for o in page.get("Contents", []):
                out[o["Key"]] = o["Size"]
        return out

    def put(self, path, key):
        self.s3.upload_file(str(path), self.b, key)

    def delete(self, key):
        self.s3.delete_object(Bucket=self.b, Key=key)


class IBM(AWS):
    def __init__(self, bucket, prefix):
        import ibm_boto3
        from ibm_botocore.client import Config
        self.s3 = ibm_boto3.client(
            "s3", ibm_api_key_id=os.environ["IBM_COS_API_KEY"],
            ibm_service_instance_id=os.environ["IBM_COS_INSTANCE_ID"],
            config=Config(signature_version="oauth"), endpoint_url=os.environ["IBM_COS_ENDPOINT"])
        self.b = bucket; self.prefix = prefix


class Azure:
    def __init__(self, bucket, prefix):
        from azure.storage.blob import BlobServiceClient
        svc = BlobServiceClient.from_connection_string(os.environ["AZURE_STORAGE_CONNECTION_STRING"])
        self.c = svc.get_container_client(bucket); self.prefix = prefix

    def list(self):
        return {b.name: b.size for b in self.c.list_blobs(name_starts_with=self.prefix or None)}

    def put(self, path, key):
        with open(path, "rb") as fh:
            self.c.upload_blob(key, fh, overwrite=True)

    def delete(self, key):
        self.c.delete_blob(key)


class GCP:
    def __init__(self, bucket, prefix):
        from google.cloud import storage
        self.b = storage.Client().bucket(bucket); self.prefix = prefix; self.client = self.b.client

    def list(self):
        return {b.name: b.size for b in self.client.list_blobs(self.b, prefix=self.prefix or None)}

    def put(self, path, key):
        self.b.blob(key).upload_from_filename(str(path))

    def delete(self, key):
        self.b.blob(key).delete()


BACKENDS = {"local": Local, "aws": AWS, "azure": Azure, "gcp": GCP, "ibm": IBM}


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--root", default="datalake")
    ap.add_argument("--cloud", required=True, choices=BACKENDS)
    ap.add_argument("--bucket", required=True)
    ap.add_argument("--prefix", default="")
    ap.add_argument("--prune", action="store_true")
    ap.add_argument("--dry-run", action="store_true")
    a = ap.parse_args()
    lake = Path(a.root) / "lake"
    pre = a.prefix.strip("/") + "/" if a.prefix.strip("/") else ""
    local = {pre + f.relative_to(lake).as_posix(): f for f in lake.rglob("*.parquet")}
    be = BACKENDS[a.cloud](a.bucket, pre)
    remote = be.list()
    up = [k for k, f in local.items() if remote.get(k) != f.stat().st_size]
    rm = [k for k in remote if k not in local] if a.prune else []
    for k in up:
        print(("subiría  " if a.dry_run else "subiendo ") + k)
        if not a.dry_run:
            be.put(local[k], k)
    for k in rm:
        print(("borraría " if a.dry_run else "borrando ") + k)
        if not a.dry_run:
            be.delete(k)
    print(f"Local: {len(local)} archivos | ya estaban: {len(local) - len(up)} | subidos: {len(up)} | borrados: {len(rm)}")


if __name__ == "__main__":
    main()
