#!/usr/bin/env bash
#
# Turns HTTPS on (or off) for the admin area. Run it ON THE PI, from the app folder:
#
#     scripts/setup-https.sh                  # use this Pi's IP address
#     scripts/setup-https.sh 192.168.1.50     # or give the address/name people type to reach it
#     scripts/setup-https.sh --off            # back to plain HTTP (the old behaviour)
#
# Safe to run again (e.g. if the Pi's address changes). What it does:
#   1. writes HTTPS_ADDRESS=<address> into .env
#   2. restarts the proxy (Caddy, see proxy/Caddyfile), which makes a certificate for that address
#   3. saves the certificate admins need to install as ./soarin-https.crt and prints its fingerprint
#   4. checks that https://<address>/admin answers
#
# The kiosk keeps working at http://<address>:8080/ - nothing to change on the kiosk computer.
#
# Give the Pi a FIXED address first (a "DHCP reservation" in the router's settings). The
# certificate is only valid for the address given here; if it changes, run this script again.

set -euo pipefail

die() { echo "ERROR: $*" >&2; exit 1; }

cd "$(dirname "$0")/.."
[ -f .env ] || die "no .env file here ($(pwd)). Run this from the soarin-timesheet folder on the Pi."
command -v docker >/dev/null || die "docker is not installed."

CA_FILE=/data/caddy/pki/authorities/local/root.crt   # inside the proxy container

# Sets KEY=VALUE in .env, replacing an existing line or adding one at the end.
set_env() {
    local key=$1 value=$2
    if grep -q "^${key}=" .env; then
        sed -i "s|^${key}=.*|${key}=${value}|" .env
    else
        printf '\n# Set by scripts/setup-https.sh (empty = HTTPS off)\n%s=%s\n' "$key" "$value" >> .env
    fi
}

kiosk_port=$(sed -n 's/^APP_PORT=//p' .env | tail -1)
kiosk_port=${kiosk_port:-8080}
# The host port HTTPS is published on: always 443 on a real server. Only GitHub's CI sets
# CI_HTTPS_PORT in .env (some CI runners already use 443 - see docker-compose.yml), and the
# HTTPS check below has to knock on that port instead.
https_port=$(sed -n 's/^CI_HTTPS_PORT=//p' .env | tail -1)
https_port=${https_port:-443}

# ---- off -------------------------------------------------------------------------------------
if [ "${1:-}" = "--off" ]; then
    set_env HTTPS_ADDRESS ""
    docker compose up -d
    echo
    echo "HTTPS is OFF. Admin area and kiosk: http://<pi-address>:${kiosk_port}/ (as before)."
    exit 0
fi

# ---- on --------------------------------------------------------------------------------------
address=${1:-}
if [ -z "$address" ]; then
    # The first address the Pi has on the network (e.g. 192.168.1.50).
    address=$(hostname -I 2>/dev/null | awk '{print $1}')
    [ -n "$address" ] || die "couldn't work out this Pi's address - give it, e.g. scripts/setup-https.sh 192.168.1.50"
    echo "Using this Pi's address: $address   (give a different one as an argument if needed)"
fi
case "$address" in
    http://*|https://*|*/*|*:*) die "give just the address, like 192.168.1.50 or soarin.local (no http://, port or path)" ;;
esac
[[ "$address" =~ ^[A-Za-z0-9.-]+$ ]] || die "'$address' doesn't look like an IP address or name"

set_env HTTPS_ADDRESS "$address"
echo "Starting the proxy with HTTPS for $address ..."
docker compose up -d

# Caddy creates its certificate authority a moment after starting.
for _ in $(seq 1 30); do
    docker compose exec -T proxy test -f "$CA_FILE" 2>/dev/null && break
    sleep 2
done
docker compose exec -T proxy cat "$CA_FILE" > soarin-https.crt 2>/dev/null \
    || die "the proxy didn't create its certificate. See: docker compose logs proxy --tail 50"

fingerprint="(install openssl to show it)"
if command -v openssl >/dev/null; then
    fingerprint=$(openssl x509 -in soarin-https.crt -noout -fingerprint -sha256 | cut -d= -f2)
fi

# Check HTTPS really works, trusting only our own certificate. --connect-to sends the request to
# this Pi even if the name doesn't resolve here (and to ${https_port}, which is 443 except in
# CI). Quiet (-s, no -S) because the first tries normally fail while Caddy is still starting; a
# real failure is reported below.
ok=no
for _ in $(seq 1 40); do
    if curl -fs -o /dev/null --max-time 5 --cacert soarin-https.crt \
            --connect-to "${address}:443:127.0.0.1:${https_port}" "https://${address}/admin/login"; then
        ok=yes; break
    fi
    sleep 2
done

echo
if [ "$ok" = yes ]; then
    echo "HTTPS is ON and working."
else
    echo "WARNING: HTTPS didn't answer yet. Check: docker compose ps   and   docker compose logs proxy --tail 50"
fi
cat <<EOF

  Admin area:  https://${address}/admin     (http:// admin addresses now redirect here)
  Kiosk:       http://${address}:${kiosk_port}/   (unchanged - nothing to do on the kiosk computer)

Next, on EACH computer/phone that admins use, install the certificate once so the browser
trusts the site (otherwise it shows a "not private" warning):

  1. On that device, open   http://${address}/soarin-https.crt   (or copy ./soarin-https.crt over)
  2. Check its SHA-256 fingerprint matches:
       ${fingerprint}
  3. Install it as a trusted root certificate - see README -> "HTTPS" for Windows, Mac,
     iPhone/iPad, Android and Chromebook steps.
EOF
