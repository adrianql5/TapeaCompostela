# TapeaCompostela

Una API REST con Spring Boot para los bares de tapas de Santiago. Los clientes buscan locales en un mapa, escriben reseñas y suman puntos con cada visita; con esos puntos canjean recompensas, que el dueño del local valida escaneando un QR firmado.

| Carpeta | Qué hay |
|---|---|
| `backend/` | La API REST con Spring Boot (Gradle) |
| `frontend/clientes/` | La web de los clientes: mapa, reseñas, recompensas y el QR para canjear |
| `frontend/propietarios/` | La web de los dueños: sus locales, sus recompensas y el escáner de QR |
| `compose.yaml` | La base de datos PostgreSQL |
| `compose-keycloak.yaml`, `keycloak/` | Keycloak, para el perfil `oidc` |

## Requisitos

- **Java 25**. Gradle se descarga solo con `./gradlew`.
- **Docker** en marcha: Spring Boot arranca PostgreSQL con `compose.yaml` al iniciar. Sin Docker, `bootRun` falla.

## Arrancar

```bash
cd backend
./gradlew bootRun          # arranca también PostgreSQL (Docker) y carga los datos de prueba
```

Spring Boot sirve también las dos webs:

- Clientes: http://localhost:8080/clientes/index.html (`adrianql5` / `password`)
- Propietarios: http://localhost:8080/propietarios/index.html (`hugoocoto` / `password`)
- Documentación de la API (Swagger UI): http://localhost:8080/swagger-ui.html

Para la demo en directo con móviles, `./arrancar-demo.sh` lo arranca todo: el backend, un túnel HTTPS de Cloudflare y la web de clientes en el portátil. Además, cambia los QR de la presentación (`../demo/…pptx`, u otra que se le pase como argumento) por los de la dirección nueva del túnel: el de la portada abre la web de clientes y el de la diapositiva de la demo, la de propietarios. Necesita `brew install cloudflared qrencode`. Se para con Ctrl+C.

Los datos de prueba (20 locales, 13 usuarios y unos canjes de ejemplo) están en `backend/src/main/resources/sql/` y se cargan cada vez que arranca.

## Arrancar con Keycloak (perfil `oidc`)

Con este perfil los tokens no los da `POST /auth/login`, sino Keycloak. La API solo comprueba su firma.

```bash
docker compose -f compose-keycloak.yaml up -d                 # Keycloak en http://localhost:8180 (admin / admin)
cd backend
./gradlew bootRun --args='--spring.profiles.active=oidc'
```

El realm `tapeacompostela` se importa al arrancar con los mismos usuarios (`adrianql5` y `hugoocoto`, contraseña `password`). Un token se pide así:

```bash
curl -s http://localhost:8180/realms/tapeacompostela/protocol/openid-connect/token \
  -d grant_type=password -d client_id=tapeacompostela-app -d username=hugoocoto -d password=password
```

El `access_token` de la respuesta se manda en la cabecera `Authorization: Bearer <token>` de cada petición.

## Fallos conocidos y mejoras

- **Dos canjes a la vez pueden gastar los mismos puntos.** Para canjear se lee el saldo del usuario, se comprueba y se resta con `setPoints`. Si el mismo usuario manda dos canjes en el mismo instante, las dos transacciones pueden leer el saldo antiguo y el resultado final pierde una de las restas. Mejora: restar con un `UPDATE` condicional (`... WHERE points >= coste`) o bloquear la fila del usuario mientras dura el canje.
- **La web de clientes no tiene botón para devolver un canje.** El backend ya lo permite (`DELETE /redemptions/{id}`: el canje pasa a `CANCELLED` y se devuelven los puntos), pero desde la web solo se puede probar con Swagger o `curl`. Mejora: un botón «Devolver» en la pantalla del QR del canje.
- **Los puntos sirven en cualquier local.** Los puntos son un único saldo del usuario (`users.points`), así que los conseguidos con las visitas o reseñas de un dueño se pueden gastar en las recompensas de un local de otro dueño. Ese dueño acaba pagando recompensas que no ha generado su local. Mejora: guardar los puntos por local (o por dueño) y gastar en cada recompensa solo los del mismo dueño.
- **Los tokens se guardan en `localStorage`.** Cualquier script de la página puede leerlos, así que un fallo de XSS se llevaría el JWT y el refresh token. Mejora: guardar el refresh token en una cookie `HttpOnly`, que JavaScript no puede leer.
- **Solo funciona en local.** Todo va por `http://localhost`. Para usarla de verdad hay que desplegarla en un servidor con HTTPS: sin él, quien escuche la red ve los tokens y las contraseñas del login.
- **El ETag no se aprovecha en la web.** `ShallowEtagHeaderFilter` pone un `ETag` en todos los GET que salen bien y responde `304 Not Modified` sin cuerpo si la petición trae ese valor en `If-None-Match` (con `curl` funciona). Pero Spring Security añade por defecto `Cache-Control: no-cache, no-store, max-age=0, must-revalidate` a todas las respuestas: con `no-store` el navegador no guarda la respuesta, así que nunca manda `If-None-Match` y siempre recibe el cuerpo entero. Mejora: poner un `Cache-Control` propio en los GET públicos que casi no cambian, como `GET /tags`, con `ResponseEntity.ok().eTag(...).cacheControl(...)`; Spring Security no cambia un `Cache-Control` que ya trae la respuesta.
- **No hay apps móviles.** Las dos webs se usan desde el navegador del móvil. Mejora: versiones nativas (o instalables) para clientes y dueños, que además abrirían la cámara para el QR sin pasar por el navegador.
