#!/usr/bin/env bash
# CI ONLY - never run this on the live server or staging.
#
# Why this exists: some of GitHub's Ubuntu runners have a program of their own (called
# "outbound-proxy") already listening on port 443 on 127.0.0.2 before our job even starts.
# docker-compose.yml publishes the proxy's HTTPS on 0.0.0.0:443 - "every address" - so Docker
# can't take the port and "docker compose up" fails with
#     failed to bind host port 0.0.0.0:443/tcp: address already in use
# Retrying doesn't help: that program keeps the port for the whole job. (Every CI run now
# recreates that program on purpose - .github/ci-squat-port-443.sh - to prove this works.) So in CI we publish the
# proxy's port 80 and 443 on FREE host ports instead. docker-compose.yml reads them from
# CI_HTTP_PORT / CI_HTTPS_PORT in .env; without them (every real server) it uses 80 and 443.
# The kiosk port (APP_PORT, 8080) is left alone: nothing on the runners uses it, and
# update.sh / rollback.sh / restore.sh find it with "docker compose port proxy 8080" anyway.
#
# What it does: picks two free ports, adds them to .env (for docker compose and
# scripts/setup-https.sh), and exports them to the following CI steps through $GITHUB_ENV, so
# those steps can point curl at them (curl --connect-to localhost:443:127.0.0.1:$CI_HTTPS_PORT).
#
# Usage (from the repository root, after .env exists):   .github/ci-pick-ports.sh
set -euo pipefail

[ -f .env ] || { echo "ci-pick-ports.sh: run it after creating .env" >&2; exit 1; }

# Python tries to bind 0.0.0.0:<port> - exactly what Docker will do - so a port held on ANY
# address (like 127.0.0.2:443 above) counts as taken. Ports 20000-29999 are below Linux's range
# for outgoing connections (32768 and up), so an outgoing connection can't grab the port between
# this check and "docker compose up". Random order, so two different ports come out.
ports=$(python3 - <<'EOF'
import random, socket
free = []
for port in random.sample(range(20000, 30000), 10000):
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        try:
            s.bind(("0.0.0.0", port))
        except OSError:
            continue
    free.append(port)
    if len(free) == 2:
        break
print(*free)
EOF
) || ports=""
http_port="" https_port=""
read -r http_port https_port <<< "$ports" || true
[ -n "$https_port" ] || { echo "ci-pick-ports.sh: found no free ports" >&2; exit 1; }

printf '\n# CI only (.github/ci-pick-ports.sh) - never set these on a real server\nCI_HTTP_PORT=%s\nCI_HTTPS_PORT=%s\n' \
    "$http_port" "$https_port" >> .env
if [ -n "${GITHUB_ENV:-}" ]; then
    printf 'CI_HTTP_PORT=%s\nCI_HTTPS_PORT=%s\n' "$http_port" "$https_port" >> "$GITHUB_ENV"
fi

echo "Proxy ports for this CI run: 80 -> host port $http_port, 443 -> host port $https_port"
# Evidence for the log: what already listens on the usual ports on this runner (often the
# runner's own program on 127.0.0.2:443 - the reason this script exists).
sudo ss -ltnp | grep -E ':(80|443|8080) ' || echo "(nothing listens on 80, 443 or 8080 right now)"
