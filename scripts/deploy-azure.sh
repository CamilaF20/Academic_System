
#!/bin/bash
# ==============================================================================
# Despliegue / actualización en Microsoft Azure — Laboratorio 4 (UPTC Sogamoso)
# Ejecutar desde la RAÍZ del repositorio (donde está docker-compose.yml):
#     bash scripts/deploy-azure.sh
# Es repetible: si un recurso ya existe, lo reutiliza; si una Container App ya existe, la actualiza.
# Opciones por variable de entorno:
#     LOCAL_BUILD=true   construir con Docker local (linux/amd64) en vez de ACR Tasks
#     DB_ADMIN_PASSWORD, JWT_SECRET, LOCATION, RESOURCE_GROUP
# ==============================================================================
set -e

if [ ! -d "./enrollments-service-main" ]; then
  echo "❌ Ejecuta este script desde la raíz del repo (donde están las carpetas *-main)."
  exit 1
fi

LOCATION="${LOCATION:-northcentralus}"
RESOURCE_GROUP="${RESOURCE_GROUP:-rg-distribuidos-lab4-prod}"
LOCAL_BUILD="${LOCAL_BUILD:-false}"
BUILD_TAG="$(date -u +%Y%m%d%H%M%S)"   # tag único: obliga a Azure a crear una revisión nueva
BACKEND_MIN_REPLICAS=1                  # sin escalar a cero: un arranque en frío rompe el timeout de 2 s de las validaciones

# --- Reutilizar recursos existentes del grupo (mismo sufijo) ---
if [ -z "${RANDOM_SUFFIX:-}" ]; then
  EXISTING_ACR=$(az acr list --resource-group "$RESOURCE_GROUP" --query "[0].name" -o tsv 2>/dev/null || true)
  if [ -n "$EXISTING_ACR" ]; then
    RANDOM_SUFFIX=${EXISTING_ACR#acrdislab4}
    echo "♻️  Recursos existentes detectados, sufijo: $RANDOM_SUFFIX"
  else
    RANDOM_SUFFIX=$(LC_ALL=C tr -dc 'a-z0-9' < /dev/urandom | fold -w 5 | head -n 1)
  fi
fi

ACR_NAME="acrdislab4${RANDOM_SUFFIX}"
STORAGE_NAME="stgdislab4${RANDOM_SUFFIX}"
POSTGRES_SERVER="psql-distribuidos-${RANDOM_SUFFIX}"
REDIS_NAME="redis-distribuidos-${RANDOM_SUFFIX}"
CONTAINER_APP_ENV="cae-distribuidos-lab4"
DB_ADMIN_USER="dbadmin"
DB_ADMIN_PASSWORD="${DB_ADMIN_PASSWORD:-Lab4SecurePass2026!}"
JWT_SECRET="${JWT_SECRET:-uptc_sistemas_distribuidos_super_secret_jwt_key_2026_lab4!}"
RETENTION_POLICY_FILE="$(dirname "$0")/retencion_30_dias.json"

echo "📍 $LOCATION · 📦 $RESOURCE_GROUP · 🏷️  $RANDOM_SUFFIX · 🔖 tag $BUILD_TAG"
echo "👤 Suscripción: $(az account show --query name -o tsv)"

echo "🔧 Paso 1: extensiones y proveedores..."
az extension add --name containerapp --upgrade --yes 2>/dev/null || true
for ns in Microsoft.ContainerRegistry Microsoft.Cache Microsoft.Storage Microsoft.App \
          Microsoft.OperationalInsights Microsoft.DBforPostgreSQL; do
  az provider register --namespace "$ns" --wait
done

echo "📁 Paso 2: grupo de recursos..."
az group show --name "$RESOURCE_GROUP" -o none 2>/dev/null || \
  az group create --name "$RESOURCE_GROUP" --location "$LOCATION" -o none

echo "🐳 Paso 3: Container Registry ($ACR_NAME)..."
az acr show --name "$ACR_NAME" --resource-group "$RESOURCE_GROUP" -o none 2>/dev/null || \
  az acr create --resource-group "$RESOURCE_GROUP" --name "$ACR_NAME" --sku Basic --admin-enabled true -o none
ACR_LOGIN_SERVER=$(az acr show --name "$ACR_NAME" --query loginServer -o tsv)
ACR_PASSWORD=$(az acr credential show --name "$ACR_NAME" --query "passwords[0].value" -o tsv)

echo "💾 Paso 4: Storage Account ($STORAGE_NAME) y contenedores privados..."
az storage account show --name "$STORAGE_NAME" --resource-group "$RESOURCE_GROUP" -o none 2>/dev/null || \
  az storage account create --name "$STORAGE_NAME" --resource-group "$RESOURCE_GROUP" \
    --location "$LOCATION" --sku Standard_LRS --kind StorageV2 --allow-blob-public-access false -o none
STORAGE_CONN_STRING=$(az storage account show-connection-string \
  --name "$STORAGE_NAME" --resource-group "$RESOURCE_GROUP" --query connectionString -o tsv)
for container in academic-files logs-datalake; do
  az storage container create --name "$container" --account-name "$STORAGE_NAME" \
    --connection-string "$STORAGE_CONN_STRING" --public-access off -o none
done
if [ -f "$RETENTION_POLICY_FILE" ]; then
  echo "🗓️  Retención de 30 días para los datos REALES del datalake (lo simulado va en simulado/ y no se borra)..."
  az storage account management-policy create --account-name "$STORAGE_NAME" \
    --resource-group "$RESOURCE_GROUP" --policy @"$RETENTION_POLICY_FILE" -o none
fi

echo "🐘 Paso 5: PostgreSQL ($POSTGRES_SERVER)..."
az postgres flexible-server show --name "$POSTGRES_SERVER" --resource-group "$RESOURCE_GROUP" -o none 2>/dev/null || \
  az postgres flexible-server create --resource-group "$RESOURCE_GROUP" --name "$POSTGRES_SERVER" \
    --location "$LOCATION" --admin-user "$DB_ADMIN_USER" --admin-password "$DB_ADMIN_PASSWORD" \
    --sku-name Standard_B1ms --tier Burstable --storage-size 32 --backup-retention 7 \
    --public-access 0.0.0.0 --yes
# Mismos parámetros que ya funcionaron en tu despliegue anterior (la sintaxis varía según la versión del CLI).
az postgres flexible-server firewall-rule create --resource-group "$RESOURCE_GROUP" \
  --server-name "$POSTGRES_SERVER" --name AllowAzureServices \
  --start-ip-address 0.0.0.0 --end-ip-address 0.0.0.0 -o none 2>/dev/null || true
az postgres flexible-server firewall-rule create --resource-group "$RESOURCE_GROUP" \
  --server-name "$POSTGRES_SERVER" --name AllowAllTraffic \
  --start-ip-address 0.0.0.0 --end-ip-address 255.255.255.255 -o none 2>/dev/null || true
az postgres flexible-server parameter set --resource-group "$RESOURCE_GROUP" \
  --server-name "$POSTGRES_SERVER" --name require_secure_transport --value off -o none 2>/dev/null || true
for db in students_db subjects_db enrollments_db auth_db; do
  az postgres flexible-server db create --resource-group "$RESOURCE_GROUP" \
    --server-name "$POSTGRES_SERVER" --name "$db" -o none 2>/dev/null || true
done
POSTGRES_HOST="${POSTGRES_SERVER}.postgres.database.azure.com"

echo "⚡ Paso 6: Azure Managed Redis..."
az extension add --name redisenterprise --upgrade --yes 2>/dev/null || true
EXISTING_REDIS=$(az redisenterprise list --resource-group "$RESOURCE_GROUP" --query "[0].name" -o tsv 2>/dev/null || true)
if [ -n "$EXISTING_REDIS" ]; then
  REDIS_NAME="$EXISTING_REDIS"
else
  az redisenterprise create --cluster-name "$REDIS_NAME" --resource-group "$RESOURCE_GROUP" \
    --location "$LOCATION" --sku "Balanced_B0" --minimum-tls-version "1.2" \
    --public-network-access "Enabled" --access-keys-auth "Enabled" -o none
fi
REDIS_KEY=$(az redisenterprise database list-keys --cluster-name "$REDIS_NAME" \
  --resource-group "$RESOURCE_GROUP" --query primaryKey -o tsv 2>/dev/null || true)
REDIS_HOST=$(az redisenterprise show --name "$REDIS_NAME" --resource-group "$RESOURCE_GROUP" --query hostName -o tsv)
REDIS_PORT=10000

echo "🌐 Paso 7: entorno de Container Apps ($CONTAINER_APP_ENV)..."
az containerapp env show --name "$CONTAINER_APP_ENV" --resource-group "$RESOURCE_GROUP" -o none 2>/dev/null || \
  az containerapp env create --name "$CONTAINER_APP_ENV" --resource-group "$RESOURCE_GROUP" --location "$LOCATION" -o none

echo "🔨 Paso 8: construyendo imágenes con el código ACTUAL (tag $BUILD_TAG)..."
context_dir() { if [ "$1" = "frontend" ]; then echo "./frontend"; else echo "./$1-main"; fi; }
if [ "$LOCAL_BUILD" = "true" ]; then az acr login --name "$ACR_NAME"; fi
for image in auth-service students-service subjects-service enrollments-service api-gateway frontend; do
  echo "  -> $image"
  if [ "$LOCAL_BUILD" = "true" ]; then
    docker buildx build --platform linux/amd64 \
      -t "${ACR_LOGIN_SERVER}/${image}:${BUILD_TAG}" --push "$(context_dir "$image")"
  else
    az acr build --registry "$ACR_NAME" --image "${image}:${BUILD_TAG}" "$(context_dir "$image")"
  fi
done

# Crea la app si no existe; si existe, la actualiza (nueva imagen, variables y réplicas mínimas).
upsert_app() {
  local name="$1" port="$2" ingress="$3" cpu="$4" memory="$5" min_replicas="$6"; shift 6
  local image="${ACR_LOGIN_SERVER}/${name}:${BUILD_TAG}"
  if az containerapp show --name "$name" --resource-group "$RESOURCE_GROUP" -o none 2>/dev/null; then
    echo "  -> actualizando $name"
    az containerapp update --name "$name" --resource-group "$RESOURCE_GROUP" \
      --image "$image" --min-replicas "$min_replicas" --set-env-vars "$@" -o none
  else
    echo "  -> creando $name"
    az containerapp create --name "$name" --resource-group "$RESOURCE_GROUP" \
      --environment "$CONTAINER_APP_ENV" --image "$image" \
      --registry-server "$ACR_LOGIN_SERVER" --registry-username "$ACR_NAME" --registry-password "$ACR_PASSWORD" \
      --target-port "$port" --ingress "$ingress" --cpu "$cpu" --memory "$memory" \
      --min-replicas "$min_replicas" --env-vars "$@" -o none
    az containerapp ingress update --name "$name" --resource-group "$RESOURCE_GROUP" --allow-insecure true -o none 2>/dev/null || true
  fi
}
fqdn_of() {
  az containerapp show --name "$1" --resource-group "$RESOURCE_GROUP" \
    --query properties.configuration.ingress.fqdn -o tsv
}

echo "🚀 Paso 9: microservicios internos..."
upsert_app auth-service 8084 internal 0.25 0.5Gi $BACKEND_MIN_REPLICAS \
  "SERVER_PORT=8084" "DB_HOST=${POSTGRES_HOST}" "DB_PORT=5432" "DB_NAME=auth_db" \
  "DB_USERNAME=${DB_ADMIN_USER}" "DB_PASSWORD=${DB_ADMIN_PASSWORD}" "JWT_SECRET=${JWT_SECRET}"

upsert_app students-service 8081 internal 0.25 0.5Gi $BACKEND_MIN_REPLICAS \
  "SERVER_PORT=8081" "DB_HOST=${POSTGRES_HOST}" "DB_PORT=5432" "DB_NAME=students_db" \
  "DB_USERNAME=${DB_ADMIN_USER}" "DB_PASSWORD=${DB_ADMIN_PASSWORD}" \
  "AZURE_STORAGE_CONNECTION_STRING=${STORAGE_CONN_STRING}" "AZURE_STORAGE_CONTAINER_NAME=academic-files" \
  "SEED_ENABLED=true"

upsert_app subjects-service 8082 internal 0.25 0.5Gi $BACKEND_MIN_REPLICAS \
  "SERVER_PORT=8082" "DB_HOST=${POSTGRES_HOST}" "DB_PORT=5432" "DB_NAME=subjects_db" \
  "DB_USERNAME=${DB_ADMIN_USER}" "DB_PASSWORD=${DB_ADMIN_PASSWORD}" \
  "AZURE_STORAGE_CONNECTION_STRING=${STORAGE_CONN_STRING}" "AZURE_STORAGE_CONTAINER_NAME=academic-files" \
  "SEED_ENABLED=true"

AUTH_FQDN=$(fqdn_of auth-service)
STUDENTS_FQDN=$(fqdn_of students-service)
SUBJECTS_FQDN=$(fqdn_of subjects-service)

# enrollments-service consulta a students y subjects al inscribir: sin estas URLs apuntaría a localhost y daría 503.
upsert_app enrollments-service 8083 internal 0.5 1.0Gi $BACKEND_MIN_REPLICAS \
  "SERVER_PORT=8083" "DB_HOST=${POSTGRES_HOST}" "DB_PORT=5432" "DB_NAME=enrollments_db" \
  "DB_USERNAME=${DB_ADMIN_USER}" "DB_PASSWORD=${DB_ADMIN_PASSWORD}" \
  "STUDENTS_SERVICE_URL=https://${STUDENTS_FQDN}" "SUBJECTS_SERVICE_URL=https://${SUBJECTS_FQDN}"
ENROLLMENTS_FQDN=$(fqdn_of enrollments-service)

echo "🚪 Paso 10: API Gateway (público)..."
upsert_app api-gateway 8080 external 0.5 1.0Gi $BACKEND_MIN_REPLICAS \
  "SERVER_PORT=8080" "AUTH_SERVICE_URL=https://${AUTH_FQDN}" "STUDENTS_SERVICE_URL=https://${STUDENTS_FQDN}" \
  "SUBJECTS_SERVICE_URL=https://${SUBJECTS_FQDN}" "ENROLLMENTS_SERVICE_URL=https://${ENROLLMENTS_FQDN}" \
  "REDIS_HOST=${REDIS_HOST}" "REDIS_PORT=${REDIS_PORT}" "REDIS_PASSWORD=${REDIS_KEY}" "REDIS_SSL=true" \
  "JWT_SECRET=${JWT_SECRET}" "GATEWAY_SECURITY_ENABLED=true" "GATEWAY_CACHE_ENABLED=true" \
  "GATEWAY_CACHE_TTL_SECONDS=180"
GATEWAY_PUBLIC_URL="https://$(fqdn_of api-gateway)"

echo "💻 Paso 11: Frontend (público)..."
# El frontend deduce la URL del gateway por el nombre del host (frontend.* -> api-gateway.*): no usa variable de entorno.
upsert_app frontend 80 external 0.25 0.5Gi 0 "NODE_ENV=production"
FRONTEND_PUBLIC_URL="https://$(fqdn_of frontend)"

echo "=========================================================================="
echo "🎉 Despliegue completado"
echo "🌐 Frontend:  $FRONTEND_PUBLIC_URL"
echo "🚪 Gateway:   $GATEWAY_PUBLIC_URL   (salud: $GATEWAY_PUBLIC_URL/actuator/health)"
echo "💾 Storage:   $STORAGE_NAME  (contenedores privados: academic-files, logs-datalake)"
echo "🔑 Admin: admin@uptc.edu.co / Admin123*"
echo "Para el datalake, exporta la cadena de conexión SIN guardarla en el repo:"
echo "  export AZURE_STORAGE_CONNECTION_STRING=\"\$(az storage account show-connection-string -g $RESOURCE_GROUP -n $STORAGE_NAME --query connectionString -o tsv)\""
echo "=========================================================================="
