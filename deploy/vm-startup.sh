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
# Every container's log is rotated at 10 MB, three files kept (threat model T87): Docker's json-file
# driver keeps everything by default, and a full disk stops the record's writes. The engine reads this
# file at start and applies it to containers created after; every container below is created anew.
if [ ! -f /etc/docker/daemon.json ]; then
  printf '%s\n' '{"log-driver":"json-file","log-opts":{"max-size":"10m","max-file":"3"}}' > /etc/docker/daemon.json
  systemctl restart docker
elif ! grep -q '"max-size"' /etc/docker/daemon.json; then
  echo "WARNING: /etc/docker/daemon.json has no log size limit; left unchanged"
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
# The organizer's one-time bootstrap code (a secret, never printed); the event itself is created by
# the organizer's signed commands. Each event keeps its record in its own folder.
ORGANIZER_CODE=$(meta ferforge-organizer-code)
EVENT_FOLDER=$(meta ferforge-event-folder)
case "$EVENT_FOLDER" in
  "" | *[!a-z0-9-]*) EVENT_FOLDER=event ;;
esac
# Slice S5, both optional and secret (never printed): the address of the off-site copy (Neon), and
# the receipt key made once on the organizer's laptop, so a machine rebuilt after a lost disk keeps
# the key every judge's app has pinned (threat model T33, failure rows 4i).
OFFSITE_URL=$(meta ferforge-offsite-url)
OFFSITE_KEY=$(meta ferforge-offsite-key) # encrypts the off-site copy before it leaves (never printed)
SERVER_KEY=$(meta ferforge-server-key)
SERVER_KEY_PUBLIC=$(meta ferforge-server-key-public)
# Slice S6, optional and secret (never printed): the Hedera testnet account that pays, the anchor
# topic and its submit key (ADR 0016). All four or none.
HEDERA_OPERATOR_ID=$(meta ferforge-hedera-operator-id)
HEDERA_OPERATOR_KEY=$(meta ferforge-hedera-operator-key)
HEDERA_TOPIC=$(meta ferforge-hedera-topic)
HEDERA_SUBMIT_KEY=$(meta ferforge-hedera-submit-key)
# Slice S8, optional: the project that pays for the AI helpers. No key: the server uses this machine's
# own service account, which may only call the model (threat model T75).
AI_PROJECT=$(meta ferforge-ai-project)
# Slice S7, optional, both or none: the images of the Python fairness service and of the CORBA bridge.
FAIRNESS_IMAGE=$(meta ferforge-fairness-image)
BRIDGE_IMAGE=$(meta ferforge-bridge-image)
BRIDGE=""
if [ -n "$FAIRNESS_IMAGE" ] && [ -n "$BRIDGE_IMAGE" ]; then BRIDGE="bridge:7070"; fi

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
  KEY_DIR="/var/lib/ferforge/$EVENT_FOLDER"
  if [ -n "$SERVER_KEY" ] && [ -n "$SERVER_KEY_PUBLIC" ] && [ ! -f "$KEY_DIR/server-key.pk8" ]; then
    mkdir -p "$KEY_DIR"
    (umask 077 && printf '%s' "$SERVER_KEY" > "$KEY_DIR/server-key.pk8")
    printf '%s' "$SERVER_KEY_PUBLIC" > "$KEY_DIR/server-key.pub"
    chown -R 10001 "$KEY_DIR"
  fi
  unset SERVER_KEY
  # Ports are published on the private-network address only; the cloud firewall also blocks them.
  # Locked down (threat model T86 to T89): read-only root file system with a small in-memory /tmp
  # (Java's temporary files and the broker's temporary store), no Linux capability, no privilege
  # gain, memory and process limits, its own log limit; restarted when it exits.
  docker run -d --name ferforge-server --restart unless-stopped \
    --read-only --tmpfs /tmp:rw,noexec,nosuid,size=64m --cap-drop ALL --security-opt no-new-privileges \
    --memory 640m --memory-swap 640m --pids-limit 1024 --log-opt max-size=10m --log-opt max-file=3 \
    -p "$TS_IP:1099:1099" -p "$TS_IP:1100:1100" -p "$TS_IP:61616:61616" -p "$TS_IP:9876:9876/udp" \
    -v /var/lib/ferforge:/data \
    -e FERFORGE_DATA="/data/$EVENT_FOLDER" \
    -e FERFORGE_RMI_HOSTNAME="$TS_IP" \
    -e FERFORGE_ORGANIZER_CODE="$ORGANIZER_CODE" \
    -e FERFORGE_OFFSITE_URL="$OFFSITE_URL" \
    -e FERFORGE_OFFSITE_KEY="$OFFSITE_KEY" \
    -e FERFORGE_HEDERA_OPERATOR_ID="$HEDERA_OPERATOR_ID" \
    -e FERFORGE_HEDERA_OPERATOR_KEY="$HEDERA_OPERATOR_KEY" \
    -e FERFORGE_HEDERA_TOPIC="$HEDERA_TOPIC" \
    -e FERFORGE_HEDERA_SUBMIT_KEY="$HEDERA_SUBMIT_KEY" \
    -e FERFORGE_AI_PROJECT="$AI_PROJECT" \
    -e FERFORGE_BRIDGE="$BRIDGE" \
    "$IMAGE"
  unset HEDERA_OPERATOR_KEY HEDERA_SUBMIT_KEY OFFSITE_KEY
  # The server's start line (ports, record size, key fingerprint; never a code) goes to the serial
  # console: wait for it, up to two minutes, instead of guessing how long the start takes.
  for _ in $(seq 1 60); do
    docker logs ferforge-server 2>&1 | grep -q "Fer forge server ready" && break
    sleep 2
  done
  docker logs ferforge-server 2>&1 | grep -E "Fer forge server ready|Exception|ERROR" | tail -5 || true
  echo "server container health: $(docker inspect -f '{{.State.Health.Status}}' ferforge-server 2>/dev/null || echo unknown)"

  # The fairness analysis, after the server: if it fails to start, scoring still runs. Its two
  # containers publish no port and sit on an internal network (no way in or out of the machine)
  # that only the server joins (threat model T55). They keep nothing, so their disks are read-only.
  start_fairness() {
    docker pull -q "$FAIRNESS_IMAGE" && docker pull -q "$BRIDGE_IMAGE" || return 1
    docker network inspect ferforge-analysis >/dev/null 2>&1 || docker network create --internal ferforge-analysis >/dev/null || return 1
    docker rm -f ferforge-fairness ferforge-bridge >/dev/null 2>&1 || true
    LOCKED="--restart unless-stopped --network ferforge-analysis --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges"
    # shellcheck disable=SC2086 # LOCKED is a list of options
    docker run -d --name ferforge-fairness --network-alias fairness --memory 512m $LOCKED "$FAIRNESS_IMAGE" >/dev/null || return 1
    # shellcheck disable=SC2086
    docker run -d --name ferforge-bridge --network-alias bridge --memory 256m $LOCKED "$BRIDGE_IMAGE" >/dev/null || return 1
    docker network connect ferforge-analysis ferforge-server
  }
  if [ -n "$BRIDGE" ]; then
    start_fairness && echo "fairness analysis started" || echo "fairness analysis NOT started; scoring is not affected"
  else
    docker rm -f ferforge-fairness ferforge-bridge >/dev/null 2>&1 || true
  fi
fi

# Slice S9, optional: the web gateway and the Cloudflare tunnel that brings browsers to it. The tunnel
# connects out to Cloudflare, so no port of this machine is opened (threat model T21). The gateway reads
# the record and the comments as two read-only files, never their folder, which holds the server's key.
GATEWAY_IMAGE=$(meta ferforge-gateway-image)
TUNNEL_TOKEN=$(meta ferforge-tunnel-token)
ALLOWED_ORIGINS=$(meta ferforge-allowed-origins)
CLOUDFLARED_IMAGE=cloudflare/cloudflared:2026.12.0@sha256:cfe98613e211b393c5dd7dfd7adc4d302a16d87d7601b5f193edf343cc1e0254
RECORD_DIR="/var/lib/ferforge/$EVENT_FOLDER"
if [ -n "$GATEWAY_IMAGE" ] && [ -n "$TUNNEL_TOKEN" ] && [ -f "$RECORD_DIR/journal.jsonl" ]; then
  touch "$RECORD_DIR/feedback.jsonl" "$RECORD_DIR/digests.jsonl"
  # the other organizers' spaces (tenants): records and comments only, no key, read-only for the gateway
  mkdir -p "$RECORD_DIR/spaces" && chown 10001 "$RECORD_DIR/spaces"
  docker network inspect ferforge-web >/dev/null 2>&1 || docker network create --subnet 172.30.0.0/24 ferforge-web >/dev/null
  docker pull -q "$GATEWAY_IMAGE" && docker pull -q "$CLOUDFLARED_IMAGE"
  docker rm -f ferforge-gateway ferforge-tunnel >/dev/null 2>&1 || true
  docker run -d --name ferforge-gateway --restart unless-stopped --network ferforge-web --ip 172.30.0.10 \
    --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges --memory 512m \
    -v "$RECORD_DIR/journal.jsonl:/record/journal.jsonl:ro" \
    -v "$RECORD_DIR/feedback.jsonl:/record/feedback.jsonl:ro" \
    -v "$RECORD_DIR/digests.jsonl:/record/digests.jsonl:ro" \
    -v "$RECORD_DIR/spaces:/spaces:ro" \
    -e FERFORGE_SPACES_DIR=/spaces \
    -e FERFORGE_HOST="$TS_IP" \
    -e FERFORGE_ALLOWED_ORIGINS="$ALLOWED_ORIGINS" \
    -e FERFORGE_TRUSTED_PROXIES=172.30.0.20 \
    -e FERFORGE_HEDERA_TOPIC="$HEDERA_TOPIC" \
    -e FERFORGE_ANCHOR_EVENT="${HEDERA_TOPIC:+$EVENT_FOLDER}" \
    "$GATEWAY_IMAGE" >/dev/null
  docker run -d --name ferforge-tunnel --restart unless-stopped --network ferforge-web --ip 172.30.0.20 \
    --read-only --cap-drop ALL --security-opt no-new-privileges --memory 128m \
    -e TUNNEL_TOKEN="$TUNNEL_TOKEN" "$CLOUDFLARED_IMAGE" tunnel --no-autoupdate run >/dev/null
  unset TUNNEL_TOKEN
  sleep 10
  docker logs ferforge-gateway 2>&1 | grep -iE "ready|listening|Exception|ERROR" | tail -3 || true
  docker logs ferforge-tunnel 2>&1 | grep -iE "Registered tunnel connection|ERR" | tail -2 | sed -E 's/connIndex=[0-9]+ //' || true
fi
