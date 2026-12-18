#!/usr/bin/env bash
#
# Makes THIS Raspberry Pi trust the app's HTTPS certificate (the "Caddy Local Authority" made by
# scripts/setup-https.sh), so Chromium shows a padlock for https://<pi-address>/admin and command-line
# tools such as curl accept it. Use it on the server Pi itself, or on a Pi used as an admin computer
# or kiosk. Other devices (Windows, Mac, phones ...): see README -> "Installing the certificate on a
# device".
#
# Run it as the NORMAL DESKTOP USER (the one who uses Chromium) - NOT with sudo. It asks for your
# password itself for the system-wide part.
#
#     scripts/trust-https-on-this-pi.sh                 # on the server Pi: uses ./soarin-https.crt
#     scripts/trust-https-on-this-pi.sh 192.168.1.50    # on another Pi: downloads it from that server
#     scripts/trust-https-on-this-pi.sh --remove        # stop trusting it again
#
# What it does:
#   1. finds the certificate (./soarin-https.crt next to this script's folder, or downloads
#      http://<address>/soarin-https.crt) and prints its SHA-256 fingerprint - compare it with
#      the one setup-https.sh printed, so you know it really came from your Pi
#   2. Chromium: adds it to YOUR certificate list, ~/.pki/nssdb. Chromium on Linux reads trusted
#      certificates from there, not from the system list. This also covers the kiosk browser
#      started by setup-kiosk-autostart.sh, as long as you run this as the kiosk's desktop user.
#   3. System list (/usr/local/share/ca-certificates) for curl, scripts, etc. Needs sudo.
# Then close ALL Chromium windows and open it again.
#
# Safe to run again (e.g. after setup-https.sh made a new certificate): the old entry is replaced.

set -euo pipefail

die() { echo "ERROR: $*" >&2; exit 1; }

NICKNAME="Soarin HTTPS"                                    # the name in Chromium's certificate list
NSSDB="sql:$HOME/.pki/nssdb"                               # Chromium's list ("sql:" = the modern format)
SYSTEM_CERT=/usr/local/share/ca-certificates/soarin-https.crt

[ "$(id -u)" -ne 0 ] || die "run this as the normal desktop user, not with sudo (Chromium's list is per user)."

# certutil (the tool that edits Chromium's list) comes in the libnss3-tools package.
need_certutil() {
    if ! command -v certutil >/dev/null; then
        echo "Installing libnss3-tools (for certutil)..."
        sudo apt-get install -y libnss3-tools
    fi
}

# ---- remove ----------------------------------------------------------------------------------
if [ "${1:-}" = "--remove" ]; then
    need_certutil
    certutil -d "$NSSDB" -D -n "$NICKNAME" 2>/dev/null && echo "Removed from Chromium's list." \
        || echo "It wasn't in Chromium's list."
    if [ -f "$SYSTEM_CERT" ]; then
        sudo rm "$SYSTEM_CERT"
        sudo update-ca-certificates --fresh >/dev/null
        echo "Removed from the system list."
    fi
    echo "Done. Close all Chromium windows and open it again."
    exit 0
fi

# ---- 1. find the certificate -----------------------------------------------------------------
app_dir=$(cd "$(dirname "$0")/.." && pwd)
address=${1:-}
cert=""
if [ -z "$address" ] && [ -f "$app_dir/soarin-https.crt" ]; then
    cert="$app_dir/soarin-https.crt"
    echo "Using $cert (saved by setup-https.sh)."
else
    [ -n "$address" ] || die "no soarin-https.crt here - give the server Pi's address, e.g. $0 192.168.1.50"
    cert=$(mktemp --suffix=.crt)
    trap 'rm -f "$cert"' EXIT
    echo "Downloading http://${address}/soarin-https.crt ..."
    curl -fsS --max-time 10 -o "$cert" "http://${address}/soarin-https.crt" \
        || die "couldn't download it. Is HTTPS turned on (scripts/setup-https.sh on the server Pi)?"
fi

command -v openssl >/dev/null || die "openssl is missing: sudo apt-get install -y openssl"
openssl x509 -in "$cert" -noout >/dev/null 2>&1 || die "that file isn't a certificate."
echo
echo "Certificate fingerprint (compare with what setup-https.sh printed):"
echo "    $(openssl x509 -in "$cert" -noout -fingerprint -sha256 | cut -d= -f2)"
echo

# ---- 2. Chromium (this user) -----------------------------------------------------------------
need_certutil
mkdir -p "$HOME/.pki/nssdb"
# A brand-new list has to be created first (Chromium does this itself the first time it runs).
if [ ! -f "$HOME/.pki/nssdb/cert9.db" ]; then
    certutil -d "$NSSDB" -N --empty-password
fi
# Replace any older copy (e.g. from before setup-https.sh was run again).
certutil -d "$NSSDB" -D -n "$NICKNAME" 2>/dev/null || true
# -t "C,," = trusted to vouch for websites (the "C" in the first of the three trust fields).
certutil -d "$NSSDB" -A -t "C,," -n "$NICKNAME" -i "$cert"
certutil -d "$NSSDB" -L | grep -q "$NICKNAME" || die "it didn't appear in Chromium's list."
echo "Added to Chromium's certificate list (~/.pki/nssdb) as \"$NICKNAME\"."

# ---- 3. system list (curl, scripts) ----------------------------------------------------------
sudo cp "$cert" "$SYSTEM_CERT"
sudo chmod 644 "$SYSTEM_CERT"
sudo update-ca-certificates >/dev/null
echo "Added to the system certificate list."

cat <<EOF

Done. Now:
  1. Close ALL Chromium windows (including the kiosk window) and open Chromium again.
  2. Open https://<server-pi-address>/admin - padlock, no warning. On the server Pi itself use its
     network address (e.g. https://192.168.1.50/admin), not "localhost": the certificate is made
     for the address in HTTPS_ADDRESS.
  Firefox (if you use it) keeps its own list - see README -> "Installing the certificate on a device".
  To undo: $0 --remove
EOF
