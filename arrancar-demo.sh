#!/usr/bin/env bash
# Arranca la demo en directo de TapeaCompostela con un solo comando:
#   1. Docker (la base de datos) y el backend de Spring Boot, que sirve la API y las dos webs
#   2. Un túnel de Cloudflare: una dirección https:// pública que llega a este portátil, porque el
#      navegador del móvil solo deja usar la cámara en páginas HTTPS
#   3. Los QR de la presentación cambiados por los de esta dirección: el de la portada abre la web de clientes
#      (para el público) y el de la diapositiva de la demo, la de propietarios (para Hugo)
#   4. La web de clientes en este portátil
#   5. Si el Android está conectado por cable con depuración USB, su pantalla en el portátil (scrcpy)
#
# Uso:   ./arrancar-demo.sh [presentación.pptx]          Ctrl+C para pararlo todo
#        Sin argumento, usa ../demo/TapeaCompostela · Demo técnica (corta).pptx
# Necesita: Docker, Java 25, cloudflared y qrencode (brew install cloudflared qrencode)
# Como la base de datos se crea de cero en cada arranque, cada demo empieza con los datos de prueba intactos.

set -u
cd "$(dirname "$0")"
PRESENTACION="${1:-../demo/TapeaCompostela · Demo técnica (corta).pptx}"
LOGS="$(mktemp -d -t tapeacompostela-demo)"
PORT=8080

say()  { printf '\n\033[1;35m▸ %s\033[0m\n' "$*"; }
fail() { printf '\n\033[1;31m✗ %s\033[0m\n' "$*" >&2; exit 1; }

# ---------- Comprobaciones ----------
for cmd in docker cloudflared qrencode curl; do
  command -v "$cmd" >/dev/null || fail "Falta $cmd. Instálalo con: brew install $cmd"
done
if lsof -nP -iTCP:$PORT -sTCP:LISTEN >/dev/null 2>&1; then
  fail "El puerto $PORT ya está ocupado: ¿hay otro backend arrancado? Páralo antes de seguir."
fi

# ---------- Parar todo al salir ----------
PIDS=""
cleanup() {
  trap - INT TERM EXIT
  say "Parando la demo…"
  for pid in $PIDS; do kill "$pid" 2>/dev/null; done
  # bootRun ejecuta la app en un proceso hijo del demonio de Gradle: si sigue escuchando, se para aquí
  sleep 2
  lsof -nP -tiTCP:$PORT -sTCP:LISTEN 2>/dev/null | xargs kill 2>/dev/null
  echo "Listo. Los logs se quedan en $LOGS"
}
trap cleanup INT TERM EXIT

# Que el Mac no se duerma ni apague la pantalla durante la demo
caffeinate -dims & PIDS="$PIDS $!"

# ---------- 1. Docker ----------
if ! docker info >/dev/null 2>&1; then
  say "Abriendo Docker…"
  open -a Docker
  for _ in $(seq 1 60); do docker info >/dev/null 2>&1 && break; sleep 2; done
  docker info >/dev/null 2>&1 || fail "Docker no ha arrancado en 2 minutos."
fi

# ---------- 2. Backend ----------
say "Arrancando el backend (la primera vez tarda un poco más)…"
(cd backend && exec ./gradlew bootRun --console=plain) > "$LOGS/backend.log" 2>&1 & PIDS="$PIDS $!"
for _ in $(seq 1 120); do
  curl -sf -o /dev/null "http://localhost:$PORT/clientes/index.html" && break
  sleep 2
done
curl -sf -o /dev/null "http://localhost:$PORT/clientes/index.html" \
  || fail "El backend no responde en 4 minutos. Mira $LOGS/backend.log"
echo "Backend listo en http://localhost:$PORT"

# ---------- 3. Túnel ----------
say "Abriendo el túnel HTTPS…"
# --protocol http2: el túnel va por TCP 443. Por defecto usa QUIC (UDP), que muchas redes, como la de la
# universidad, bloquean: entonces da una dirección pero nunca llega a conectarse
cloudflared tunnel --no-autoupdate --protocol http2 --url "http://localhost:$PORT" > "$LOGS/tunel.log" 2>&1 & PIDS="$PIDS $!"
URL=""
for _ in $(seq 1 60); do
  URL="$(grep -Eo 'https://[a-z0-9-]+\.trycloudflare\.com' "$LOGS/tunel.log" | head -1)"
  [ -n "$URL" ] && grep -q "Registered tunnel connection" "$LOGS/tunel.log" && break
  sleep 1
done
[ -n "$URL" ] || fail "cloudflared no ha dado una dirección. Mira $LOGS/tunel.log"
grep -q "Registered tunnel connection" "$LOGS/tunel.log" \
  || fail "El túnel no conecta con Cloudflare: prueba con otra red (por ejemplo, los datos del móvil). Mira $LOGS/tunel.log"
echo "Túnel listo en $URL (la dirección puede tardar unos segundos más en funcionar desde el móvil)"

PROPIETARIOS="$URL/propietarios/index.html"
CLIENTES="http://localhost:$PORT/clientes/index.html"

# ---------- 4. Los QR de la presentación ----------
# La presentación lleva dos imágenes con nombre fijo, ppt/media/qr-clientes.png y qr-propietarios.png.
# Un .pptx es un zip: basta con generar los QR nuevos con esos nombres y meterlos en él con zip.
actualizar_presentacion() {
  if [ ! -f "$PRESENTACION" ]; then
    echo "No encuentro la presentación ($PRESENTACION): sus QR no se actualizan."
    return
  fi
  if ! unzip -l "$PRESENTACION" | grep -q "ppt/media/qr-clientes.png"; then
    echo "La presentación no tiene los QR de la demo (ppt/media/qr-clientes.png): no se toca."
    return
  fi
  local ruta nombre
  ruta="$(cd "$(dirname "$PRESENTACION")" && pwd)/$(basename "$PRESENTACION")"
  nombre="$(basename "$PRESENTACION")"
  # Si PowerPoint la tiene abierta, se guarda y se cierra antes de tocarla (luego se vuelve a abrir)
  if pgrep -x "Microsoft PowerPoint" >/dev/null; then
    osascript - "$nombre" >/dev/null 2>&1 <<'APPLESCRIPT'
on run argv
  tell application "Microsoft PowerPoint"
    repeat with p in (every presentation)
      if name of p is (item 1 of argv) then close p saving yes
    end repeat
  end tell
end run
APPLESCRIPT
  fi
  mkdir -p "$LOGS/pptx/ppt/media"
  qrencode -s 12 -m 2 -o "$LOGS/pptx/ppt/media/qr-clientes.png" "$URL/clientes/index.html"
  qrencode -s 12 -m 2 -o "$LOGS/pptx/ppt/media/qr-propietarios.png" "$PROPIETARIOS"
  if (cd "$LOGS/pptx" && zip -q "$ruta" ppt/media/qr-clientes.png ppt/media/qr-propietarios.png); then
    echo "QR de la presentación actualizados: $nombre"
    open "$ruta"
  else
    echo "No se han podido cambiar los QR de la presentación."
  fi
}
say "Poniendo los QR nuevos en la presentación…"
actualizar_presentacion

# ---------- 5. La web de clientes en el portátil ----------
open "$CLIENTES"

# Pantalla del Android en el portátil, si está conectado por cable
if command -v scrcpy >/dev/null && command -v adb >/dev/null && adb get-state >/dev/null 2>&1; then
  scrcpy --stay-awake --no-audio --window-title "Android de Hugo" > "$LOGS/scrcpy.log" 2>&1 & PIDS="$PIDS $!"
  ANDROID="se ve en la ventana «Android de Hugo» (scrcpy)"
else
  ANDROID="no está conectado por cable: no se proyecta"
fi

clear
cat <<EOF
TapeaCompostela · demo en marcha                        Ctrl+C para pararlo todo

  Portátil · clientes      $CLIENTES
                           adrianql5 / password

  Público · clientes       $URL/clientes/index.html
                           QR de la portada: crear cuenta, o lucia_sdc / password

  Android · propietarios   $PROPIETARIOS
                           hugoocoto / password · QR de la diapositiva de la demo
                           La pantalla del Android $ANDROID

  Swagger                  http://localhost:$PORT/swagger-ui.html
  Logs                     $LOGS

Hugo: este es el mismo QR que el de la presentación
EOF
qrencode -t ansiutf8 -m 2 "$PROPIETARIOS"
echo "Mientras esté encendido, cualquiera con la dirección puede usar la API: ciérralo al acabar."

# Seguir vivo hasta Ctrl+C, o hasta que se caiga el backend
wait
