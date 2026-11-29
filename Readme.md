# TapeaCompostela

| Carpeta | Qué hay |
|---|---|
| `backend/` | La API REST con Spring Boot (Gradle) |
| `frontend/clientes/` | La web de los clientes: mapa, reseñas, recompensas y el QR para canjear |
| `frontend/propietarios/` | La web de los dueños: sus locales, sus recompensas y el escáner de QR |
| `compose.yaml` | La base de datos PostgreSQL |
| `compose-keycloak.yaml`, `keycloak/` | Keycloak, para el perfil `oidc` |

## Arrancar

```bash
cd backend
./gradlew bootRun          # arranca también PostgreSQL (Docker) y carga los datos de prueba
```

Spring Boot sirve también las dos webs:

- Clientes: http://localhost:8080/clientes/index.html (`adrianql5` / `password`)
- Propietarios: http://localhost:8080/propietarios/index.html (`hugoocoto` / `password`)

## Fallos conocidos y mejoras

- **Dos canjes a la vez pueden gastar los mismos puntos.** Para canjear se lee el saldo del usuario, se comprueba y se resta con `setPoints`. Si el mismo usuario manda dos canjes en el mismo instante, las dos transacciones pueden leer el saldo antiguo y el resultado final pierde una de las restas. Mejora: restar con un `UPDATE` condicional (`... WHERE points >= coste`) o bloquear la fila del usuario mientras dura el canje.
- **La web de clientes no tiene botón para devolver un canje.** El backend ya lo permite (`DELETE /redemptions/{id}`: el canje pasa a `CANCELLED` y se devuelven los puntos), pero desde la web solo se puede probar con Swagger o `curl`. Mejora: un botón «Devolver» en la pantalla del QR del canje.
- **Los puntos sirven en cualquier local.** Los puntos son un único saldo del usuario (`users.points`), así que los conseguidos con las visitas o reseñas de un dueño se pueden gastar en las recompensas de un local de otro dueño. Ese dueño acaba pagando recompensas que no ha generado su local. Mejora: guardar los puntos por local (o por dueño) y gastar en cada recompensa solo los del mismo dueño.
