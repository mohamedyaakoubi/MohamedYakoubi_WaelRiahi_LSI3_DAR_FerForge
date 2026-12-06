# CORBA bridge image (Java 8, ADR 0017). Build from the repository root, after building the jar in a
# Java 8 container (README, "The fairness service and the CORBA bridge"):
#   docker build -f deploy/bridge.Dockerfile -t ferforge-bridge .
# The base image is pinned by digest so a moved tag cannot change it (threat model T17).
FROM eclipse-temurin:8u514-b01-jre@sha256:df1a421b9cf9de7afab93da138f4107b6cafcf8464789d812bd983054e599acb

RUN useradd --system --uid 10003 --no-create-home ferforge-bridge
COPY corba-bridge/target/ferforge-corba-bridge.jar /app/ferforge-corba-bridge.jar
USER ferforge-bridge

# The line protocol's port. Reached only from the container network (threat model T55): never published.
EXPOSE 7070

# The bridge never reads Java serialization; it refuses to start without this filter (threat model T53).
ENTRYPOINT ["java", "-Djdk.serialFilter=!*", "-jar", "/app/ferforge-corba-bridge.jar"]
