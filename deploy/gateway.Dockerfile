# Web gateway image. Build from the repository root after `./mvnw -pl gateway -am package`:
#   docker build -f deploy/gateway.Dockerfile -t ferforge-gateway .
# The base image is pinned by digest so a moved tag cannot change it (threat model T17).
FROM eclipse-temurin:25-jre@sha256:9d77fb5aea608a432ba5d27f56955e785b8f7f2f646672f702d1c662d4de556c

# Not the score server's user (10001): this process must not be able to read the server's private
# receipt key, even if its folder were mounted by mistake (design section 13).
RUN useradd --system --uid 10002 --no-create-home gateway

COPY gateway/target/ferforge-gateway.jar /app/ferforge-gateway.jar

USER gateway
ENV FERFORGE_GATEWAY_HOST=0.0.0.0 \
    FERFORGE_RECORD_FILE=/record/journal.jsonl \
    FERFORGE_COMMENTS_FILE=/record/feedback.jsonl \
    FERFORGE_DIGESTS_FILE=/record/digests.jsonl

# Plain HTTP for the TLS proxy in front of it; never published to the internet directly.
EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/ferforge-gateway.jar"]
