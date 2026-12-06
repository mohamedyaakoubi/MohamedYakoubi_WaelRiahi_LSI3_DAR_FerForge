# Judge bot image (design F20): one container is one extra judge machine. Build from the repository
# root after `./mvnw -pl judge-bot -am package`:
#   docker build -f deploy/judge-bot.Dockerfile -t ferforge-judge-bot .
# Start bots with deploy/bots/run_bots.py, which hands each container its one-time code as a
# read-only file (threat model T100). The base image is pinned by digest, like the server's (T17).
FROM eclipse-temurin:25-jre@sha256:9d77fb5aea608a432ba5d27f56955e785b8f7f2f646672f702d1c662d4de556c

RUN useradd --system --uid 10001 --no-create-home ferforge

COPY judge-bot/target/ferforge-judge-bot.jar /app/ferforge-judge-bot.jar

# No root, and the bot writes only its results file (a mounted folder) and its outbox, if any.
USER ferforge
WORKDIR /tmp
ENV FERFORGE_RESULT=/tmp/judge-bot-result.txt

# The deserialization allow-list is installed by the program itself at start (SerialFilters.installJvmFilter).
ENTRYPOINT ["java", "-jar", "/app/ferforge-judge-bot.jar"]
