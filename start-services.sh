#!/bin/bash
set -e

export DB_USERNAME=postgres
export DB_PASSWORD=postgres
export RABBITMQ_HOST=localhost
export RABBITMQ_PORT=5672
export RABBITMQ_USERNAME=ticketera
export RABBITMQ_PASSWORD=ticketera

export JWT_PUBLIC_KEY='-----BEGIN PUBLIC KEY-----
MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAowm1cF/YMbiVuct4VwJc
tM64ZKsxD5iND5vdp5eJigaAVXfGr8Rjph5aftpRd48LzdOpVNw3qKF1d9ihBWam
XrnV9yzPr4+TApiWC1133cd77E2Y2L1Bbzj12voeijuroQmxlTSQWcQNs1UAwGxh
OWHHOuFQ/lHvWfBiNRJk40nerhT80K6W6Saq+oUHmRE5tvusHK/qz6xgz47JbP+N
v2/UtwbvhNEpxgkU1fOtjcpRiHFnarxMnMWHNAQbYK6CijnEEx1yVVBUIZpwORHa
SQD7P3OWMpQhyd859i/eO7oThbfUWAQbNE0MPTv9VheoFnVE2Ybf0Mr/KaaRCK4d
VwIDAQAB
-----END PUBLIC KEY-----'

export JWT_PRIVATE_KEY='-----BEGIN PRIVATE KEY-----
MIIEvgIBADANBgkqhkiG9w0BAQEFAASCBKgwggSkAgEAAoIBAQCjCbVwX9gxuJW5
y3hXAly0zrhkqzEPmI0Pm92nl4mKBoBVd8avxGOmHlp+2lF3jwvN06lU3DeooXV3
2KEFZqZeudX3LM+vj5MCmJYLXXfdx3vsTZjYvUFvOPXa+h6KO6uhCbGVNJBZxA2z
VQDAbGE5Ycc64VD+Ue9Z8GI1EmTjSd6uFPzQrpbpJqr6hQeZETm2+6wcr+rPrGDP
jsls/42/b9S3Bu+E0SnGCRTV862NylGIcWdqvEycxYc0BBtgroKKOcQTHXJVUFQh
mnA5EdpJAPs/c5YylCHJ3zn2L947uhOFt9RYBBs0TQw9O/1WF6gWdUTZht/Qyv8p
ppEIrh1XAgMBAAECggEAUJRw14yXZuOrJLv6y05AkaCGJEM0KVglh+xqXfWYpd5W
uWdMjPzMn4LrCT1P/H53wA/35hg9bhv22ff4hZnZaoIAzXyZXVThvOu7ZPyaTMPW
bNFhVOYdHCKT6NmsFHgveJU47tye567tco/1oiUu3FSGSoSoKjpGyTX04/QmZusG
oE6Hs/NcRNvvW91fklwgFy9Wta4gq63DUv9x8VOSsJSRmltERYfneLh1zbPEsDdA
h9O/V/mpaiovN3Ft66/DufU3avCLjypYrp5z9dq+ynoZFdT4DJqvncoE9eZNQumA
Ua434LkxT/AREBlzxpyeHtvZynPkFs00bTGK+/NQkQKBgQDReZ4FG+23uTnUrxgG
4xq+zxfgrOKF2YqGFEraq0dFY7ewAdlHKwlUXjEPjq1fr8nZ7gW5WLHmeb4TIYsr
GcAO/AOPUJ5+OzwvnDQUOkHo51U+1b1F2Q6zuduWc1n7ozEFAS5oLW+XQa8cErio
CCv6EVWvDM7Wr9XRCLPNf5dsXwKBgQDHP8HqbrJoJN3bvd6cczJwmu5EflB2S5Ki
51Agy444cIbpVnb0++T1Li5SaiPZm50NTSuY/H7ulUCt22l6Al0gtL/TV0ErILnp
EFlWe/cljucuX4Ag/ucPK5OL3Vn1RRvQTOyNA3EZkQfB1biQVaesQPfnoSBHEgKR
GadXCIdyCQKBgEXV7umzIvCCbxZJ/Y+mPS9p6YL9AFQxb24966q1OYCXuxCRvTdt
0KFw+Zg/L+vbtkbShNQDDuRQqB7GqxgGcLJOMH2iGgTpiKoywGYR+hFEtnXJWl2j
/LPMfbnN4Sz0fg42E5ulsjNSMagBUdCrUMYA63j9oyON4ZHb/d2/8OKvAoGBAJXH
9gw3XuIvJKB1oQzXBEnmDctrcS0cLoVLgc7Fdooy/RgXqaEMYtd0+dl2dLC27F79
bhK5bOoJRO/tCuNvN3bIqZND+ndjSJ5Nbfs3gVi4jk0r+XPUavnadjYkFeXtJ7V0
vjZbKgBgKAaslOvbmApDZJi5ZTxH66oMMOGaRceRAoGBALt1+p1Q0MdByTXEQ4wO
x8q8o/V5scvbOnA5IEaiIs3Xdq+Jtia+sKE76JbGLEhAPycSJXf9WqU/4pqIekMS
PwChLW9vzWvD5RGJNBUKWIKNrszou0ETVjnWJC0AwsV0AFWxcdryT1sOC3rhTLIp
gAdPx3D1SlM6kclVZA12fBZC
-----END PRIVATE KEY-----'

export SERVICE_TOKEN=test-service-token-secret
export INITIAL_ADMIN_EMAIL=admin@ticketera.local
export INITIAL_ADMIN_PASSWORD=Admin123456!

echo "Starting microservices..."
java -jar ms-identidad/target/ms-identidad-1.0.0.jar > /tmp/ms-identidad.log 2>&1 &
MS_IDENTIDAD_PID=$!
echo "Started ms-identidad (PID: $MS_IDENTIDAD_PID)"
sleep 3

java -jar ms-eventos/target/ms-eventos-1.0.0.jar > /tmp/ms-eventos.log 2>&1 &
MS_EVENTOS_PID=$!
echo "Started ms-eventos (PID: $MS_EVENTOS_PID)"
sleep 3

java -jar ms-ventas/target/ms-ventas-1.0.0.jar > /tmp/ms-ventas.log 2>&1 &
MS_VENTAS_PID=$!
echo "Started ms-ventas (PID: $MS_VENTAS_PID)"
sleep 3

java -jar ms-bitacora/target/ms-bitacora-1.0.0.jar > /tmp/ms-bitacora.log 2>&1 &
MS_BITACORA_PID=$!
echo "Started ms-bitacora (PID: $MS_BITACORA_PID)"
sleep 5

echo "All services started. Logs available at /tmp/ms-*.log"
