#!/usr/bin/env bash
# Local load run (design N1, N2; docs/load-test.md): the score server and the web gateway in Docker,
# hardened as on the cloud machine, then 30 judges spread over 10 containers (each container has its
# own address, so heartbeats stay under the server's 5 a second per address) and 100 WebSocket
# viewers in one container. Prints no code: the organizer's bootstrap code and the judges' codes live
# only in a Docker volume (ff-load-work) and in the processes' memory.
#
# Build first:  ./mvnw -pl server,gateway,organizer-app,load-test -am verify
# Usage:
#   load-test/run-local.sh up                 images, network, server, gateway, organizer, event
#   load-test/run-local.sh run NAME PAUSE_MS  new codes and round NAME, then the load; results in OUT/NAME
#   load-test/run-local.sh reset-probe NAME   timed calls while the server container restarts
#   load-test/run-local.sh down               removes the containers, the network and the volumes
# Environment: OUT (results folder, default ./load-results), JUDGES_PER_CONTAINER (3), CONTAINERS (10),
# VIEWERS (100), DURATION_S (viewers' run length, default 90), DATA_IN_MEMORY (for up; default 0).
set -euo pipefail
REPO=$(cd "$(dirname "$0")/.." && pwd)
OUT=${OUT:-$REPO/load-results}
NET=ff-load
SERVER_IP=172.31.0.10
GATEWAY_IP=172.31.0.11
ORIGIN=http://localhost:4173
JRE=eclipse-temurin:25-jre@sha256:9d77fb5aea608a432ba5d27f56955e785b8f7f2f646672f702d1c662d4de556c
JUDGES_PER_CONTAINER=${JUDGES_PER_CONTAINER:-3}
CONTAINERS=${CONTAINERS:-10}
VIEWERS=${VIEWERS:-100}
DURATION_S=${DURATION_S:-90}
export MSYS_NO_PATHCONV=1
host_path() { if command -v cygpath >/dev/null; then cygpath -m "$1"; else echo "$1"; fi; }
R=$(host_path "$REPO")

# The organizer tool in a container; its key and the codes file stay in the work volume.
organizer() {
  docker run --rm --network $NET -v ff-load-work:/work -v "$R/events:/repo/events:ro" -v "$R/grids:/repo/grids:ro" \
    -v "$R/organizer-app/target/ferforge-organizer.jar:/app/organizer.jar:ro" \
    -e FERFORGE_HOST=$SERVER_IP -e FERFORGE_ORGANIZER_PROFILE=organizer-load "$@"
}
org() { organizer $JRE java -Duser.home=/work -jar /app/organizer.jar "$@" 2>&1 | { grep -v SLF4J || true; }; }

case "${1:-}" in
up)
  docker build -q -f "$R/deploy/server.Dockerfile" -t ferforge-server:load "$R" | cut -c1-19
  # the gateway's context: its Dockerfile and its jar only (the root .dockerignore admits the server jar alone)
  (cd "$REPO" && tar -cf - deploy/gateway.Dockerfile gateway/target/ferforge-gateway.jar) \
    | docker build -q -f deploy/gateway.Dockerfile -t ferforge-gateway:load - | cut -c1-19
  docker network inspect $NET >/dev/null 2>&1 || docker network create --subnet 172.31.0.0/24 $NET >/dev/null
  # DATA_IN_MEMORY=1 keeps the record on an in-memory file system: a diagnostic run that shows what
  # the rest of the system costs when this machine's disk flushes are slow (docs/load-test.md).
  if [ "${DATA_IN_MEMORY:-0}" = 1 ]; then
    docker volume create --driver local --opt type=tmpfs --opt device=tmpfs --opt o=size=256m,uid=10001 ff-load-data >/dev/null
  else
    docker volume create ff-load-data >/dev/null
  fi
  docker volume create ff-load-work >/dev/null
  # a fresh organizer bootstrap code, written into the work volume only
  docker run --rm -v ff-load-work:/work $JRE bash -c \
    "umask 077; tr -dc 'ABCDEFGHJKLMNPQRSTUVWXYZ' </dev/urandom | head -c 24 > /work/organizer-code; chown 10001 /work/organizer-code"
  docker run --rm -v ff-load-data:/data $JRE bash -c "mkdir -p /data/load && chown -R 10001 /data"
  docker rm -f ff-server ff-gateway >/dev/null 2>&1 || true
  # The same locks as deploy/vm-startup.sh; the network is Docker's instead of the private network.
  docker run -d --name ff-server --network $NET --ip $SERVER_IP --restart unless-stopped \
    --read-only --tmpfs /tmp:rw,noexec,nosuid,size=64m --cap-drop ALL --security-opt no-new-privileges \
    --memory 640m --memory-swap 640m --pids-limit 1024 --log-opt max-size=10m --log-opt max-file=3 \
    -v ff-load-data:/data -v ff-load-work:/work:ro -e FERFORGE_DATA=/data/load -e FERFORGE_RMI_HOSTNAME=$SERVER_IP \
    --entrypoint bash ferforge-server:load -c \
    'FERFORGE_ORGANIZER_CODE=$(cat /work/organizer-code) exec java -XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError -jar /app/ferforge-server.jar' >/dev/null
  for _ in $(seq 1 60); do docker logs ff-server 2>&1 | grep -q "Fer forge server ready" && break; sleep 1; done
  docker logs ff-server 2>&1 | grep -E "Fer forge server ready|Exception" | tail -2
  echo "== organizer"
  organizer $JRE bash -c 'FERFORGE_ORGANIZER_CODE=$(cat /work/organizer-code) java -Duser.home=/work -jar /app/organizer.jar enroll' 2>&1 | { grep -v SLF4J || true; }
  org create-event /repo/events/load-test.json
  docker run -d --name ff-gateway --network $NET --ip $GATEWAY_IP --restart unless-stopped \
    --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges --memory 512m \
    --mount type=volume,src=ff-load-data,dst=/record/journal.jsonl,volume-subpath=load/journal.jsonl,readonly \
    --mount type=volume,src=ff-load-data,dst=/record/feedback.jsonl,volume-subpath=load/feedback.jsonl,readonly \
    -e FERFORGE_HOST=$SERVER_IP -e FERFORGE_ALLOWED_ORIGINS=$ORIGIN ferforge-gateway:load >/dev/null
  sleep 5
  docker ps --filter name=ff- --format '{{.Names}}: {{.Status}}'
  ;;
run)
  NAME=${2:?give a run name, for example a}
  PAUSE=${3:-2000}
  DIR="$OUT/$NAME"
  mkdir -p "$DIR"
  TOTAL=$((JUDGES_PER_CONTAINER * CONTAINERS))
  IDS=$(for i in $(seq -w 1 "$TOTAL"); do printf '%s-%s ' "$NAME" "$i"; done)
  echo "== round $NAME: $TOTAL judges ($CONTAINERS containers x $JUDGES_PER_CONTAINER), $VIEWERS viewers, mean pause $PAUSE ms"
  org close-round "$(cat "$OUT/.last-round" 2>/dev/null || echo none)" >/dev/null || true
  # the organizer tool adds to a codes file; a run name used before must not hand out old codes
  docker run --rm -v ff-load-work:/work $JRE rm -f "/work/codes-$NAME.csv"
  # shellcheck disable=SC2086 # one argument per judge id
  org issue-codes "/work/codes-$NAME.csv" --hours 6 $IDS | sed -E 's/written to .*/written to the work volume/'
  org open-round "$NAME" 1800
  echo "$NAME" > "$OUT/.last-round"
  D=$(host_path "$DIR")
  START_AT=$(( $(date +%s) * 1000 + 25000 ))
  # Docker's own samples, one a second, for the CPU and memory of every container
  ( while [ ! -f "$DIR/.stop" ]; do
      docker stats --no-stream --format '{{.Name}},{{.CPUPerc}},{{.MemUsage}},{{.PIDs}}' 2>/dev/null \
        | awk -F, -v t="$(date +%s)" -v s="$DIR/stats.txt" -v p="$DIR/pids.txt" \
            '{print t","$1","$2","$3 >> s; print t","$1","$4 >> p}'
      sleep 1
    done ) &
  STATS=$!
  docker rm -f ff-viewers >/dev/null 2>&1 || true
  docker run -d --name ff-viewers --network $NET -v "$R/load-test/target/ferforge-load-test.jar:/app/load.jar:ro" -v "$D:/out" \
    -e FERFORGE_GATEWAY=http://$GATEWAY_IP:8080 -e FERFORGE_ORIGIN=$ORIGIN -e FERFORGE_VIEWERS="$VIEWERS" \
    -e FERFORGE_DURATION_S="$DURATION_S" -e FERFORGE_OUT=/out/viewers.csv $JRE java -jar /app/load.jar viewers >/dev/null
  for c in $(seq 1 "$CONTAINERS"); do
    docker rm -f "ff-judges-$c" >/dev/null 2>&1 || true
    docker run -d --name "ff-judges-$c" --network $NET -v ff-load-work:/work:ro \
      -v "$R/load-test/target/ferforge-load-test.jar:/app/load.jar:ro" -v "$D:/out" \
      -e FERFORGE_HOST=$SERVER_IP -e FERFORGE_CODES_FILE="/work/codes-$NAME.csv" \
      -e FERFORGE_JUDGE_FROM=$(( (c - 1) * JUDGES_PER_CONTAINER )) -e FERFORGE_JUDGE_COUNT="$JUDGES_PER_CONTAINER" \
      -e FERFORGE_PAUSE_MS="$PAUSE" -e FERFORGE_START_AT="$START_AT" -e FERFORGE_STAY_S=15 -e FERFORGE_SEED="$c" \
      -e FERFORGE_SOURCE="judges-$c" -e FERFORGE_OUT="/out/judges-$c.csv" $JRE java -jar /app/load.jar judges >/dev/null
  done
  for c in $(seq 1 "$CONTAINERS"); do docker wait "ff-judges-$c" >/dev/null; done
  docker wait ff-viewers >/dev/null
  touch "$DIR/.stop"; wait $STATS 2>/dev/null || true; rm -f "$DIR/.stop"
  for c in $(seq 1 "$CONTAINERS"); do docker logs "ff-judges-$c" 2>&1 | { grep -v SLF4J || true; } > "$DIR/judges-$c.console.txt"; docker rm "ff-judges-$c" >/dev/null; done
  docker logs ff-viewers 2>&1 | { grep -v SLF4J || true; } > "$DIR/viewers.console.txt"; docker rm ff-viewers >/dev/null
  org status > "$DIR/status.txt" 2>&1 || true
  docker run --rm -v "$R/load-test/target/ferforge-load-test.jar:/app/load.jar:ro" -v "$D:/out" $JRE java -jar /app/load.jar report /out
  ;;
reset-probe)
  NAME=${2:-reset}
  DIR="$OUT/$NAME"
  mkdir -p "$DIR"
  D=$(host_path "$DIR")
  docker rm -f ff-probe >/dev/null 2>&1 || true
  docker run -d --name ff-probe --network $NET -v "$R/load-test/target/ferforge-load-test.jar:/app/load.jar:ro" -v "$D:/out" \
    -e FERFORGE_HOST=$SERVER_IP -e FERFORGE_DURATION_S=75 -e FERFORGE_OUT=/out/probe-pause.txt $JRE java -jar /app/load.jar reset-probe >/dev/null
  # 1. A frozen server (no answer at all, as a machine that vanished): the container is paused for 30 s.
  sleep 10; echo "paused at $(date -u +%T)"; docker pause ff-server >/dev/null
  sleep 30; docker unpause ff-server >/dev/null; echo "unpaused at $(date -u +%T)"
  docker wait ff-probe >/dev/null; docker rm ff-probe >/dev/null
  tail -4 "$DIR/probe-pause.txt"
  # 2. A restart (the process ends and starts again, as a reboot to deploy).
  docker run -d --name ff-probe --network $NET -v "$R/load-test/target/ferforge-load-test.jar:/app/load.jar:ro" -v "$D:/out" \
    -e FERFORGE_HOST=$SERVER_IP -e FERFORGE_DURATION_S=45 -e FERFORGE_OUT=/out/probe-restart.txt $JRE java -jar /app/load.jar reset-probe >/dev/null
  sleep 10; echo "restart at $(date -u +%T)"; docker restart ff-server >/dev/null
  docker wait ff-probe >/dev/null; docker rm ff-probe >/dev/null
  tail -4 "$DIR/probe-restart.txt"
  ;;
down)
  docker rm -f ff-server ff-gateway ff-viewers ff-probe $(for c in $(seq 1 "$CONTAINERS"); do echo "ff-judges-$c"; done) >/dev/null 2>&1 || true
  docker network rm $NET >/dev/null 2>&1 || true
  docker volume rm ff-load-data ff-load-work >/dev/null 2>&1 || true
  ;;
*)
  sed -n 2,16p "$0"; exit 2 ;;
esac
