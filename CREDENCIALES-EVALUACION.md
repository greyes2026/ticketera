# Credenciales de evaluación – Ticketera

Cuentas de prueba disponibles para evaluar los distintos perfiles del sistema.

## Administrador

| Email | Contraseña | Rol |
|---|---|---|
| admin@ticketera.local | `Admin123456!` | ADMINISTRADOR |

## Clientes

| Email | Contraseña | Rol |
|---|---|---|
| juan_perez@gmail.com | `jp123456` | CLIENTE |
| ana-sosa@gmail.com | `anita1990` | CLIENTE |
| luis-lopez@outlook.com | `Luis1234` | CLIENTE |
| nora_vera@gme.com | `Nora1234` | CLIENTE |
| hugo.soto@outlook.com | `Hugo1234` | CLIENTE |
| tomas-cruz@icloud.com | `Toma1234` | CLIENTE |

## Organizadores (Event Owners)

| Email | Contraseña | Roles |
|---|---|---|
| leo.ruiz@gmail.com | `leon1234` | CLIENTE, EVENT_OWNER |
| elena.rios@outlook.com | `flor1234` | CLIENTE, EVENT_OWNER |
| bruno.lara@yahoo.com | `bruno123` | CLIENTE, EVENT_OWNER |
| carlacarla.vega@icloud.com | `carla123` | CLIENTE, EVENT_OWNER |

## Observaciones

- Las cuentas y sus roles fueron contrastados con la base de datos `ticketera_identidad`.
- Los organizadores también tienen el rol `CLIENTE`.
- La contraseña del administrador corresponde a `INITIAL_ADMIN_PASSWORD` en `.env`.
