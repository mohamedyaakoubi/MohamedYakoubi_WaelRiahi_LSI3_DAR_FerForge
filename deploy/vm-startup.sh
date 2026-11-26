#!/bin/bash
# Startup script of the cloud machine (runs as root at every boot).
# 1. Installs Docker and Tailscale once. 2. Joins the private network: the first time, `tailscale up`
#    prints a login link in the serial console, which a team member opens to approve the machine.
# 3. Runs the score server container, advertising only the private-network address for RMI.
# To deploy a new image: set the instance metadata key ferforge-image, then reboot the machine.
# The machine has no SSH access from the internet; this script's output goes to the serial console.
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive

if ! command -v docker >/dev/null; then
  apt-get update -q && apt-get install -yq docker.io
  systemctl enable --now docker
fi
if ! command -v tailscale >/dev/null; then
  curl -fsSL https://tailscale.com/install.sh | sh
fi
systemctl enable --now tailscaled

# Waits for the login link to be approved (the link appears in the serial console output).
tailscale up --hostname=ferforge-1 --accept-dns=false

TS_IP=$(tailscale ip -4)
meta() { curl -sf -H "Metadata-Flavor: Google" "http://metadata.google.internal/computeMetadata/v1/instance/attributes/$1" || true; }
IMAGE=$(meta ferforge-image)
CODES=$(meta ferforge-enroll-codes)
TEAMS=$(meta ferforge-teams)
SECONDS_OPEN=$(meta ferforge-round-seconds)

if [ -n "$IMAGE" ]; then
  # Registry login with the machine account's short-lived token from the metadata server (no key
  # file on the machine, nothing printed). The account may only read images.
  TOKEN=$(curl -sf -H "Metadata-Flavor: Google" \
    "http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token" \
    | sed -E 's/.*"access_token":"([^"]+)".*/\1/')
  printf '%s' "$TOKEN" | docker login -u oauth2accesstoken --password-stdin "https://${IMAGE%%/*}" >/dev/null
  unset TOKEN
  docker pull "$IMAGE"
  docker rm -f ferforge-server >/dev/null 2>&1 || true
  mkdir -p /var/lib/ferforge && chown 10001 /var/lib/ferforge
  # Ports are published on the private-network address only; the cloud firewall also blocks them.
  docker run -d --name ferforge-server --restart unless-stopped \
    -p "$TS_IP:1099:1099" -p "$TS_IP:1100:1100" -p "$TS_IP:61616:61616" \
    -v /var/lib/ferforge:/data \
    -e FERFORGE_RMI_HOSTNAME="$TS_IP" \
    -e FERFORGE_ENROLL_CODES="$CODES" \
    -e FERFORGE_TEAMS="${TEAMS:-team-A,team-B}" \
    -e FERFORGE_ROUND_SECONDS="${SECONDS_OPEN:-3600}" \
    "$IMAGE"
  # The server's start line (ports, record size, key fingerprint; never a code) goes to the serial console.
  sleep 20
  docker logs --tail 20 ferforge-server 2>&1 || true
fi
