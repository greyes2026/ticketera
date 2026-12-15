#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

if [ -f ".env" ]; then
  set -a
  # shellcheck disable=SC1091
  source ".env"
  set +a
fi

SERVICES=("ms-identidad" "ms-eventos" "ms-ventas" "ms-bitacora" "ms-recomendaciones")
PORTS=(8081 8082 8083 8084 8085)

JAR_VERSION="${JAR_VERSION:-1.0.0}"
LOGS_DIR="${ROOT_DIR}/logs"
PIDS_DIR="${LOGS_DIR}/pids"
READY_TIMEOUT="${SERVICE_READY_TIMEOUT_SECONDS:-90}"

DB_USER="${DB_USER:-${DB_USERNAME:-${POSTGRES_USER:-}}}"
DB_PASSWORD="${DB_PASSWORD:-${POSTGRES_PASSWORD:-}}"
RABBITMQ_HOST="${RABBITMQ_HOST:-localhost}"
RABBITMQ_PORT="${RABBITMQ_PORT:-5672}"
RABBITMQ_USER="${RABBITMQ_USER:-${RABBITMQ_USERNAME:-}}"
RABBITMQ_PASSWORD="${RABBITMQ_PASSWORD:-${RABBITMQ_PASS:-}}"

is_pid_alive() {
  local pid_file="$1"
  local pid

  [ -f "$pid_file" ] || return 1
  pid="$(cat "$pid_file")"
  [[ "$pid" =~ ^[0-9]+$ ]] && kill -0 "$pid" 2>/dev/null
}

is_service_pid_running() {
  local pid_file="$1"
  local jar_name="$2"

  is_pid_alive "$pid_file" || return 1

  local pid
  local args
  pid="$(cat "$pid_file")"
  args="$(ps -p "$pid" -o args= 2>/dev/null || true)"

  [[ "$args" == *"$jar_name"* ]]
}

is_port_listening() {
  local port="$1"

  if command -v ss >/dev/null 2>&1; then
    ss -H -ltn "sport = :${port}" 2>/dev/null | grep -q .
    return $?
  fi

  python3 - "$port" <<'PY'
import socket
import sys

port = int(sys.argv[1])
with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
    s.settimeout(0.5)
    sys.exit(0 if s.connect_ex(("127.0.0.1", port)) == 0 else 1)
PY
}

validate_environment() {
  local missing=0

  for cmd in java curl ps grep; do
    if ! command -v "$cmd" >/dev/null 2>&1; then
      echo "ERROR: Comando requerido no encontrado en PATH: ${cmd}" >&2
      missing=1
    fi
  done

  if ! command -v ss >/dev/null 2>&1 &&
     ! command -v python3 >/dev/null 2>&1; then
    echo "ERROR: Se necesita ss o python3 para comprobar los puertos." >&2
    missing=1
  fi

  if [ -z "${SERVICE_TOKEN:-}" ]; then
    echo "ERROR: Falta la variable obligatoria SERVICE_TOKEN." >&2
    missing=1
  fi

  if [ -z "$DB_USER" ] || [ -z "$DB_PASSWORD" ]; then
    echo "ERROR: Faltan credenciales de PostgreSQL (DB_USER/DB_USERNAME/POSTGRES_USER y DB_PASSWORD/POSTGRES_PASSWORD)." >&2
    missing=1
  fi

  if [ -z "$RABBITMQ_USER" ] || [ -z "$RABBITMQ_PASSWORD" ]; then
    echo "ERROR: Faltan credenciales de RabbitMQ (RABBITMQ_USER/RABBITMQ_USERNAME y RABBITMQ_PASSWORD/RABBITMQ_PASS)." >&2
    missing=1
  fi

  if [ -z "${JWT_PUBLIC_KEY:-}" ]; then
    echo "ERROR: Falta la variable JWT_PUBLIC_KEY en .env." >&2
    missing=1
  fi

  if [ -z "${JWT_PRIVATE_KEY:-}" ]; then
    echo "ERROR: Falta la variable JWT_PRIVATE_KEY en .env." >&2
    missing=1
  fi

  if [ -z "${INITIAL_ADMIN_EMAIL:-}" ]; then
    echo "ERROR: Falta la variable INITIAL_ADMIN_EMAIL en .env." >&2
    missing=1
  fi

  if [ -z "${INITIAL_ADMIN_PASSWORD:-}" ]; then
    echo "ERROR: Falta la variable INITIAL_ADMIN_PASSWORD en .env." >&2
    missing=1
  fi

  for service in "${SERVICES[@]}"; do
    local jar="${ROOT_DIR}/${service}/target/${service}-${JAR_VERSION}.jar"

    if [ ! -f "$jar" ]; then
      echo "ERROR: No se encontro el JAR para ${service}: ${jar}" >&2
      missing=1
    fi
  done

  if [ "$missing" -ne 0 ]; then
    exit 1
  fi
}

check_service_ready() {
  local port="$1"
  local health_url="http://localhost:${port}/actuator/health"
  local body_file
  local body
  local code

  body_file="$(mktemp)"
  code="$(curl -s -o "$body_file" -w "%{http_code}" --max-time 3 "$health_url" 2>/dev/null || true)"
  body="$(cat "$body_file" 2>/dev/null || true)"
  rm -f "$body_file"

  if [ "$code" = "200" ] &&
     echo "$body" | grep -qE '"status"[[:space:]]*:[[:space:]]*"UP"'; then
    return 0
  fi

  return 1
}

preflight_ports_and_pids() {
  local port_conflict=0

  for i in "${!SERVICES[@]}"; do
    local service="${SERVICES[$i]}"
    local port="${PORTS[$i]}"
    local jar_name="${service}-${JAR_VERSION}.jar"
    local pid_file="${PIDS_DIR}/${service}.pid"

    if is_service_pid_running "$pid_file" "$jar_name"; then
      continue
    fi

    if [ -f "$pid_file" ]; then
      rm -f "$pid_file"
    fi

    if is_port_listening "$port"; then
      echo "ERROR: El puerto ${port} (${service}) ya esta en uso por otro proceso." >&2
      port_conflict=1
    fi
  done

  if [ "$port_conflict" -ne 0 ]; then
    exit 1
  fi
}

start_services() {
  validate_environment

  mkdir -p "$LOGS_DIR" "$PIDS_DIR"
  preflight_ports_and_pids

  for i in "${!SERVICES[@]}"; do
    local service="${SERVICES[$i]}"
    local port="${PORTS[$i]}"
    local jar_name="${service}-${JAR_VERSION}.jar"
    local jar="${ROOT_DIR}/${service}/target/${jar_name}"
    local log_file="${LOGS_DIR}/${service}.log"
    local pid_file="${PIDS_DIR}/${service}.pid"

    if is_service_pid_running "$pid_file" "$jar_name"; then
      echo "[OK] ${service} ya esta en ejecucion (PID $(cat "$pid_file"), puerto ${port})."
      continue
    fi

    echo "Iniciando ${service} en puerto ${port}..."

    local service_env=(
      "SERVER_PORT=${port}"
      "DB_USERNAME=${DB_USER}"
      "DB_PASSWORD=${DB_PASSWORD}"
      "RABBITMQ_HOST=${RABBITMQ_HOST}"
      "RABBITMQ_PORT=${RABBITMQ_PORT}"
      "RABBITMQ_USERNAME=${RABBITMQ_USER}"
      "RABBITMQ_PASSWORD=${RABBITMQ_PASSWORD}"
      "SERVICE_TOKEN=${SERVICE_TOKEN}"
      "JWT_PUBLIC_KEY=${JWT_PUBLIC_KEY}"
    )

    if [ "$service" = "ms-identidad" ]; then
      service_env+=(
        "JWT_PRIVATE_KEY=${JWT_PRIVATE_KEY}"
        "INITIAL_ADMIN_EMAIL=${INITIAL_ADMIN_EMAIL}"
        "INITIAL_ADMIN_PASSWORD=${INITIAL_ADMIN_PASSWORD}"
      )
    fi

    env "${service_env[@]}" \
      nohup java -jar "$jar" \
      > "$log_file" 2>&1 < /dev/null &

    echo $! > "$pid_file"
    echo "  PID $(cat "$pid_file") -> log: ${log_file}"
  done

  echo ""
  echo "Esperando readiness (/actuator/health -> 200 UP) de cada servicio (hasta ${READY_TIMEOUT}s por servicio)..."

  local failed_services=()

  for i in "${!SERVICES[@]}"; do
    local service="${SERVICES[$i]}"
    local port="${PORTS[$i]}"
    local jar_name="${service}-${JAR_VERSION}.jar"
    local pid_file="${PIDS_DIR}/${service}.pid"
    local ready=0
    local deadline=$((SECONDS + READY_TIMEOUT))

    while [ "$SECONDS" -lt "$deadline" ]; do
      if ! is_pid_alive "$pid_file"; then
        echo "  [FAIL]    ${service} (puerto ${port}) termino inesperadamente. Revisa ${LOGS_DIR}/${service}.log"
        failed_services+=("${service}:${port}")
        ready=-1
        break
      fi

      # El PID puede existir antes de que ps muestre el comando Java/JAR definitivo.
      # Durante ese breve intervalo se espera; no se informa un falso FAIL.
      if is_service_pid_running "$pid_file" "$jar_name" && check_service_ready "$port"; then
        ready=1
        break
      fi

      sleep 2
    done

    if [ "$ready" -eq 1 ]; then
      echo "  [READY]   ${service} (puerto ${port})"
    elif [ "$ready" -eq 0 ]; then
      echo "  [TIMEOUT] ${service} (puerto ${port}) no reporto UP en /actuator/health; revisa ${LOGS_DIR}/${service}.log"
      failed_services+=("${service}:${port}")
    fi
  done

  if [ "${#failed_services[@]}" -gt 0 ]; then
    echo ""
    echo "ERROR: Los siguientes servicios no alcanzaron estado READY: ${failed_services[*]}" >&2
    exit 1
  fi
}

stop_services() {
  for i in "${!SERVICES[@]}"; do
    local service="${SERVICES[$i]}"
    local jar_name="${service}-${JAR_VERSION}.jar"
    local pid_file="${PIDS_DIR}/${service}.pid"

    if is_service_pid_running "$pid_file" "$jar_name"; then
      local pid
      pid="$(cat "$pid_file")"

      echo "Deteniendo ${service} (PID ${pid})..."
      kill "$pid" 2>/dev/null || true

      for _ in $(seq 1 10); do
        if ! kill -0 "$pid" 2>/dev/null; then
          break
        fi
        sleep 1
      done

      if kill -0 "$pid" 2>/dev/null; then
        kill -9 "$pid" 2>/dev/null || true
      fi

      rm -f "$pid_file"
      echo "  [STOPPED] ${service}"
    else
      rm -f "$pid_file"
      echo "  [IDLE]    ${service} no estaba corriendo."
    fi
  done
}

status_services() {
  for i in "${!SERVICES[@]}"; do
    local service="${SERVICES[$i]}"
    local port="${PORTS[$i]}"
    local jar_name="${service}-${JAR_VERSION}.jar"
    local pid_file="${PIDS_DIR}/${service}.pid"

    if is_service_pid_running "$pid_file" "$jar_name"; then
      local pid
      pid="$(cat "$pid_file")"

      local state="NOT_READY"
      if check_service_ready "$port"; then
        state="READY"
      fi

      echo "${service}: corriendo (PID ${pid}, puerto ${port}, estado: ${state})"
    else
      rm -f "$pid_file"
      echo "${service}: detenido (puerto ${port})"
    fi
  done
}

usage() {
  echo "Uso: $0 {start|stop|status|restart}" >&2
  exit 1
}

case "${1:-}" in
  start)
    start_services
    ;;
  stop)
    stop_services
    ;;
  status)
    status_services
    ;;
  restart)
    stop_services
    start_services
    ;;
  *)
    usage
    ;;
esac
