#!/usr/bin/env bash
# CI ONLY - never run this on the live server or staging.
#
# Recreates, on EVERY CI run, the runner problem .github/ci-pick-ports.sh works around: some of
# GitHub's runners have their own program ("outbound-proxy") listening on 127.0.0.2:443 for the
# whole job, and then "docker compose up" failed with
#     failed to bind host port 0.0.0.0:443/tcp: address already in use
# That only happened on some runners, so a green run proved nothing. With this script every run
# has the problem, and the jobs only pass if they really don't need host port 443.
#
#   .github/ci-squat-port-443.sh           start a stand-in listener on 127.0.0.2:443 (unless the
#                                          runner already has one), then prove that Docker can't
#                                          publish port 443 any more - the real failure
#   .github/ci-squat-port-443.sh --check   at the end of a job: fail if the listener is gone, so we
#                                          know every "docker compose up" in between ran with it
set -euo pipefail

listening() { sudo ss -ltnH 'sport = :443' | grep -q '127.0.0.2:443'; }

if [ "${1:-}" = "--check" ]; then
    listening || { echo "The stand-in listener on 127.0.0.2:443 is gone - this run proved nothing" >&2; exit 1; }
    echo "127.0.0.2:443 was taken for the whole job, like on the runners that used to fail."
    exit 0
fi

if listening; then
    echo "This runner already has a program on 127.0.0.2:443 (the real one):"
else
    # A tiny web server as the stand-in. sudo because ports below 1024 need root; setsid + nohup
    # so it keeps running after this step ends (GitHub stops it when the job ends).
    sudo setsid nohup python3 -m http.server --bind 127.0.0.2 443 > /dev/null 2>&1 < /dev/null &
    for _ in $(seq 1 20); do listening && break; sleep 0.5; done
    listening || { echo "couldn't start the stand-in listener on 127.0.0.2:443" >&2; exit 1; }
    echo "Started a stand-in listener on 127.0.0.2:443:"
fi
sudo ss -ltnp 'sport = :443'

# Prove the stand-in causes the real failure: publishing host port 443 the way the old
# docker-compose.yml did ("443:443" = 0.0.0.0:443) must now fail with "address already in use".
# If it worked, the simulation would be useless, so that fails the job too.
if out=$(docker run --rm -d -p 443:443 caddy:2-alpine 2>&1); then
    docker rm -f "$out" > /dev/null 2>&1 || true
    echo "Docker could still publish port 443 - the stand-in doesn't recreate the problem" >&2
    exit 1
fi
echo "$out"
echo "$out" | grep -q 'address already in use' \
    || { echo "Docker failed for a different reason than expected (see above)" >&2; exit 1; }
echo "OK: publishing port 443 now fails exactly like on the bad runners."
