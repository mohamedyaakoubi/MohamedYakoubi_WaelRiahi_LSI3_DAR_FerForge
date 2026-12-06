# Score server image. Build from the repository root after `./mvnw -pl server -am package`:
#   docker build -f deploy/server.Dockerfile -t ferforge-server .
# The base image is pinned by digest so a moved tag cannot change it (threat model T17).
FROM eclipse-temurin:25-jre@sha256:9d77fb5aea608a432ba5d27f56955e785b8f7f2f646672f702d1c662d4de556c

RUN useradd --system --uid 10001 --no-create-home ferforge \
 && mkdir /data && chown ferforge /data

COPY server/target/ferforge-server.jar /app/ferforge-server.jar

# The process runs without root; the record and the server key live in /data.
USER ferforge
ENV FERFORGE_DATA=/data
VOLUME /data

# RMI registry, RMI service, JMS broker. Published only on the private network (see deploy/vm-startup.sh).
EXPOSE 1099 1100 61616 9876/udp

# Healthy while the RMI registry and the broker accept connections (threat model T89). It uses the
# shell already in the base image, so nothing is installed for it.
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
  CMD ["bash", "-c", "</dev/tcp/127.0.0.1/1099 && </dev/tcp/127.0.0.1/61616"]

# The heap follows the container's memory limit; out of memory, the JVM exits and Docker restarts it,
# and the server rebuilds its state from the record, instead of running on half alive (threat model T86).
# The deserialization allow-list is installed by the program itself at start (SerialFilters.installJvmFilter).
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "-XX:+ExitOnOutOfMemoryError", "-jar", "/app/ferforge-server.jar"]
