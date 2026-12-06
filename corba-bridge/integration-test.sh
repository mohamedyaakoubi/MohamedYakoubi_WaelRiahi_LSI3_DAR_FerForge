#!/bin/sh
# Java 8 to Python through CORBA for real: starts the fairness service in its own container, then
# builds the bridge and runs all its tests in a Java 8 container on the same private Docker network.
# Run it from any folder; it needs only Docker. MAVEN_VOLUME names the Docker volume that keeps
# Maven's downloads.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
root=$(dirname "$here")
# On Windows, Docker wants C:/... paths, and Git Bash must leave container paths alone.
if command -v cygpath >/dev/null 2>&1; then root=$(cygpath -m "$root"); export MSYS_NO_PATHCONV=1; fi
network=ferforge-s7-test
service=ferforge-s7-test-fairness

clean() {
  docker rm -f "$service" >/dev/null 2>&1 || true
  docker network rm "$network" >/dev/null 2>&1 || true
}
trap clean EXIT
clean

docker build -q -f "$root/deploy/fairness.Dockerfile" -t ferforge-fairness "$root"
docker network create "$network" >/dev/null
docker run -d --name "$service" --network "$network" --network-alias fairness ferforge-fairness >/dev/null
tries=0
until docker logs "$service" 2>&1 | grep -q "service ready"; do
  tries=$((tries + 1))
  if [ "$tries" -gt 30 ]; then docker logs "$service"; exit 1; fi
  sleep 1
done

docker run --rm --network "$network" -v "$root:/w" -v "${MAVEN_VOLUME:-ferforge-m2}:/root/.m2" -w /w/corba-bridge \
  -e FERFORGE_FAIRNESS_CORBALOC=corbaloc::fairness:2809/FerForgeFairness \
  maven:3.9-eclipse-temurin-8 mvn -B -ntp verify
