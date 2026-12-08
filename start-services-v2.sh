#!/bin/bash

set -a
source .env
set +a

SERVICES=("ms-identidad" "ms-eventos" "ms-ventas" "ms-bitacora")
PORTS=(8001 8002 8003 8004)
LOGS_DIR="${PWD}/logs"
KEYS_DIR="${PWD}/keys"

mkdir -p "$LOGS_DIR" "$KEYS_DIR"

echo "Starting Ticketera Microservices..."
echo "=================================="

# Note: We'll pass JWT keys as system properties, reading them from files
export JAVA_OPTS="-Dspring.rabbitmq.host=$RABBITMQ_HOST -Dspring.rabbitmq.port=$RABBITMQ_PORT -Dspring.rabbitmq.username=$RABBITMQ_USER -Dspring.rabbitmq.password=$RABBITMQ_PASSWORD -Dspring.datasource.username=$DB_USER -Dspring.datasource.password=$DB_PASSWORD"

for i in "${!SERVICES[@]}"; do
  SERVICE="${SERVICES[$i]}"
  PORT="${PORTS[$i]}"
  JAR="${SERVICE}/target/${SERVICE}-1.0.0.jar"
  LOG_FILE="${LOGS_DIR}/${SERVICE}.log"
  
  if [ ! -f "$JAR" ]; then
    echo "ERROR: JAR not found: $JAR"
    exit 1
  fi
  
  echo "Starting $SERVICE on port $PORT..."
  
  java $JAVA_OPTS \
    -Dserver.port="$PORT" \
    -Djwt.public-key="$(cat public_key.pem | tr '\n' '|')" \
    -Djwt.private-key="$(cat private_key_pkcs8.pem | tr '\n' '|')" \
    -Dservice.token="$SERVICE_TOKEN" \
    -Dinitial-admin.email="$INITIAL_ADMIN_EMAIL" \
    -Dinitial-admin.password="$INITIAL_ADMIN_PASSWORD" \
    -jar "$JAR" \
    > "$LOG_FILE" 2>&1 &
  
  SERVICE_PID=$!
  echo "$SERVICE_PID" > "${LOGS_DIR}/${SERVICE}.pid"
  echo "  PID: $SERVICE_PID"
done

echo ""
echo "All services started. Logs at: $LOGS_DIR/"
echo ""
echo "To view logs, run:"
for SERVICE in "${SERVICES[@]}"; do
  echo "  tail -f ${LOGS_DIR}/${SERVICE}.log"
done

echo ""
echo "Waiting for services to be ready (5 seconds)..."
sleep 5

echo ""
echo "Service Health Check:"
for i in "${!SERVICES[@]}"; do
  SERVICE="${SERVICES[$i]}"
  PORT="${PORTS[$i]}"
  
  if curl -s "http://localhost:${PORT}/actuator/health" > /dev/null 2>&1; then
    echo "✓ $SERVICE (port $PORT) is responding"
  else
    echo "✗ $SERVICE (port $PORT) not responding yet - check logs"
  fi
done
