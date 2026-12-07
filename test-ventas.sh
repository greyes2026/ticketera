BASE_URL="http://localhost:8083"
EVENT_ID="evt-996d9e1a"

echo "=== 1. Disponibilidad (espera 200 o 404 de dominio, NO 401 Basic Auth) ==="
curl -s -i "${BASE_URL}/api/v1/events/${EVENT_ID}/availability"
echo -e "\n"

echo "=== 2. Compra sin token (espera 401) ==="
curl -s -i -X POST "${BASE_URL}/api/v1/purchases" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: idem-no-auth-$(date +%s)" \
  -d "{\"eventId\":\"${EVENT_ID}\",\"zoneId\":\"CAMPO\",\"quantity\":1}"
echo -e "\n"

echo "=== 3. Compra con token inválido (espera 401) ==="
curl -s -i -X POST "${BASE_URL}/api/v1/purchases" \
  -H "Authorization: Bearer token.falso.invalido" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: idem-bad-jwt-$(date +%s)" \
  -d "{\"eventId\":\"${EVENT_ID}\",\"zoneId\":\"CAMPO\",\"quantity\":1}"
echo -e "\n"

if [ -n "${TOKEN:-}" ]; then
  echo "=== 4. Compra con JWT RS256 válido (rol CLIENTE) ==="
  curl -s -i -X POST "${BASE_URL}/api/v1/purchases" \
    -H "Authorization: Bearer ${TOKEN}" \
    -H "Content-Type: application/json" \
    -H "Idempotency-Key: idem-ok-$(date +%s)" \
    -H "X-Correlation-ID: corr-e2e-$(date +%s)" \
    -d "{\"eventId\":\"${EVENT_ID}\",\"zoneId\":\"CAMPO\",\"quantity\":1}"
  echo -e "\n"
else
  echo "=== 4. Compra con JWT válido: omitida (exportá TOKEN='<jwt-rs256>' para probarla) ==="
fi

echo "=== 5. Sales-close con X-Service-Token inválido (espera 401) ==="
curl -s -i -X POST "${BASE_URL}/api/v1/internal/events/${EVENT_ID}/sales-close" \
  -H "Authorization: Bearer ${TOKEN:-token-prueba}" \
  -H "X-Service-Token: token-incorrecto" \
  -H "Content-Type: application/json" \
  -d '{"configurationVersion":1}'
echo -e "\n"
=== 1. Disponibilidad (espera 200 o 404 de dominio, NO 401 Basic Auth) ===
HTTP/1.1 200 
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Transfer-Encoding: chunked
Date: Sun, 06 Dec 2026 18:12:23 GMT

{"eventId":"evt-996d9e1a","configurationVersion":1,"seats":[{"zoneId":"PLATEA","seatNumber":2,"price":25000.00},{"zoneId":"PLATEA","seatNumber":3,"price":25000.00},{"zoneId":"PLATEA","seatNumber":1,"price":25000.00}],"zones":[]}

=== 2. Compra sin token (espera 401) ===
HTTP/1.1 401 
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Transfer-Encoding: chunked
Date: Sun, 06 Dec 2026 18:12:23 GMT

{"code":"UNAUTHORIZED","message":"Credenciales inválidas o ausentes.","correlationId":"d6b6b7a2-9783-4ed4-85be-2e65e47d4ad8"}

=== 3. Compra con token inválido (espera 401) ===
HTTP/1.1 401 
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Transfer-Encoding: chunked
Date: Sun, 06 Dec 2026 18:12:23 GMT

{"code":"UNAUTHORIZED","message":"Credenciales inválidas o ausentes.","correlationId":"2c8ba176-6f73-4708-834e-add188576bc5"}

=== 4. Compra con JWT válido: omitida (exportá TOKEN='<jwt-rs256>' para probarla) ===
=== 5. Sales-close con X-Service-Token inválido (espera 401) ===
HTTP/1.1 401 
X-Content-Type-Options: nosniff
X-XSS-Protection: 0
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Pragma: no-cache
Expires: 0
X-Frame-Options: DENY
Content-Type: application/json
Transfer-Encoding: chunked
Date: Sun, 06 Dec 2026 18:12:23 GMT

{"code":"UNAUTHORIZED","message":"Credenciales inválidas o ausentes.","correlationId":""}
