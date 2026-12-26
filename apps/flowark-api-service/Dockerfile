# Flowark API image. Build from the repository root (the API needs the model, linking and dialects modules,
# docs/schema and onboarding/):
#   docker build -f apps/flowark-api-service/Dockerfile -t flowark-api .
#
# Runs on the sqlite profile with the database in /data (mount a volume there). Seeded demo data is on by default;
# set FLOWARK_SEED_ENABLED=false for real use.
#
# JAVA_BUILD_IMAGE / JAVA_RUNTIME_IMAGE: override with --build-arg (docker-compose.yml's build.args does this from
# FLOWARK_JAVA_BUILD_IMAGE / FLOWARK_JAVA_RUNTIME_IMAGE) to build from your organization's own vulnerability-patched
# Java images instead of the public eclipse-temurin ones. Keep the same OS family (Debian/Ubuntu-based): the
# runtime stage below creates its user with groupadd/useradd, which an Alpine-based image does not have.
#
# Behind a company firewall (every default below is the public site; leave a value empty to keep it):
#   MAVEN_REPO_URL           one repository that serves Maven Central and the Gradle plugin portal (an Artifactory or Nexus virtual
#                            repository). It replaces both. Read by settings.gradle as FLOWARK_MAVEN_REPO_URL.
#   GRADLE_DISTRIBUTION_URL  where the Gradle wrapper downloads Gradle from (default services.gradle.org).
#   The build stage needs python3 (it rebuilds the onboarding prompts): when JAVA_BUILD_IMAGE already has it, apt is not used.
ARG JAVA_BUILD_IMAGE=eclipse-temurin:21-jdk
ARG JAVA_RUNTIME_IMAGE=eclipse-temurin:21-jre

FROM ${JAVA_BUILD_IMAGE} AS build
ARG MAVEN_REPO_URL=""
ARG GRADLE_DISTRIBUTION_URL=""
ENV FLOWARK_MAVEN_REPO_URL=${MAVEN_REPO_URL}
RUN command -v python3 >/dev/null 2>&1 \
    || (apt-get update \
        && apt-get install -y --no-install-recommends python3 \
        && rm -rf /var/lib/apt/lists/*)
WORKDIR /src
COPY gradlew settings.gradle build.gradle ./
COPY gradle gradle
COPY config config
COPY docs/schema docs/schema
COPY onboarding onboarding
COPY apps/flowark-model apps/flowark-model
COPY apps/flowark-linking apps/flowark-linking
COPY apps/flowark-dialects apps/flowark-dialects
COPY apps/flowark-api-service apps/flowark-api-service
# A Windows checkout may have CRLF line endings; the onboarding prompts are rebuilt so the image always ships
# prompts that match the rules.
RUN sed -i 's/\r$//' gradlew && chmod +x gradlew \
    && if [ -n "$GRADLE_DISTRIBUTION_URL" ]; then \
         sed -i "s|^distributionUrl=.*|distributionUrl=${GRADLE_DISTRIBUTION_URL}|" gradle/wrapper/gradle-wrapper.properties; \
       fi \
    && python3 onboarding/build.py \
    && ./gradlew --no-daemon :apps:flowark-api-service:bootJar \
    && find apps/flowark-api-service/build/libs -name '*.jar' ! -name '*-plain.jar' -exec cp {} /src/flowark-api.jar \;

FROM ${JAVA_RUNTIME_IMAGE}
RUN groupadd --system flowark \
    && useradd --system --gid flowark --uid 10001 --home-dir /app flowark \
    && mkdir -p /app /data /dialects \
    && chown flowark:flowark /data
COPY --from=build /src/flowark-api.jar /app/flowark-api.jar
ENV SPRING_PROFILES_ACTIVE=sqlite \
    FLOWARK_SQLITE_PATH=/data/flowark.db \
    SERVER_FORWARD_HEADERS_STRATEGY=framework \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
USER flowark
WORKDIR /app
VOLUME /data
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/flowark-api.jar"]
