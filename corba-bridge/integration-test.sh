#!/bin/sh
# The fairness chain for real, on a private Docker network: the Python service in one container, the
# Java 8 bridge in another, then the score server's test in a Java 25 container.
#   1. builds the bridge and runs all its tests, with real CORBA calls from Java 8 to Python;
#   2. starts the bridge's image and runs FairnessChainTest: a signed command through RMI, TCP, CORBA
#      and Python, back to a ranking choice in the record.
# Run it from any folder; it needs only Docker. MAVEN_VOLUME names the Docker volume that keeps
# Maven's downloads.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
root=$(dirname "$here")
# On Windows, Docker wants C:/... paths, and Git Bash must leave container paths alone.
if command -v cygpath >/dev/null 2>&1; then root=$(cygpath -m "$root"); export MSYS_NO_PATHCONV=1; fi
network=ferforge-s7-test
fairness=ferforge-s7-test-fairness
bridge=ferforge-s7-test-bridge
volume=${MAVEN_VOLUME:-ferforge-m2}

clean() {
  docker rm -f "$fairness" "$bridge" >/dev/null 2>&1 || true
  docker network rm "$network" >/dev/null 2>&1 || true
}
trap clean EXIT
clean

wait_ready() {
  tries=0
  until docker logs "$1" 2>&1 | grep -q " ready on port"; do
    tries=$((tries + 1))
    if [ "$tries" -gt 30 ]; then docker logs "$1"; exit 1; fi
    sleep 1
  done
}

docker build -q -f "$root/deploy/fairness.Dockerfile" -t ferforge-fairness "$root"
docker network create "$network" >/dev/null
docker run -d --name "$fairness" --network "$network" --network-alias fairness ferforge-fairness >/dev/null
wait_ready "$fairness"

docker run --rm --network "$network" -v "$root:/w" -v "$volume:/root/.m2" -w /w/corba-bridge \
  -e FERFORGE_FAIRNESS_CORBALOC=corbaloc::fairness:2809/FerForgeFairness \
  maven:3.9-eclipse-temurin-8 mvn -B -ntp verify

docker build -q -f "$root/deploy/bridge.Dockerfile" -t ferforge-bridge "$root"
docker run -d --name "$bridge" --network "$network" --network-alias bridge ferforge-bridge >/dev/null
wait_ready "$bridge"
docker run --rm --network "$network" -v "$root:/w" -v "$volume:/root/.m2" -w /w \
  -e FERFORGE_BRIDGE_TEST=bridge:7070 \
  maven:3.9-eclipse-temurin-25 mvn -B -ntp -pl server -am test -Dtest=FairnessChainTest -Dsurefire.failIfNoSpecifiedTests=false
