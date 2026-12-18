# syntax=docker/dockerfile:1
#
# Multi-arch build (linux/amd64 + linux/arm64 for Raspberry Pi).
# The build stage runs on the builder's native platform (the jar is
# platform-independent); only the slim runtime stage is per-architecture.

FROM --platform=$BUILDPLATFORM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
# Be patient with Maven Central (GitHub issue #66). When it is busy it answers "429 Too Many
# Requests" (or 503). Maven (3.9, via its "resolver") already retries those, but only 3 times
# with a short pause, which wasn't always enough in CI. These settings retry up to 6 times,
# waiting 10 seconds (or as long as the server asks) between tries. Maven adds MAVEN_ARGS to
# every mvn command below. Harmless on the Pi: it only matters when a download fails.
ENV MAVEN_ARGS="-Daether.connector.http.retryHandler.count=6 -Daether.connector.http.retryHandler.interval=10000 -Daether.connector.http.retryHandler.serviceUnavailable=429,503"
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline
COPY src ./src
# Tests run in CI (they need Docker for Testcontainers); skip them in the image build.
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -DskipTests package

FROM eclipse-temurin:21-jre
RUN groupadd --system app && useradd --system --gid app --no-create-home app
WORKDIR /app
COPY --from=build /src/target/soarin-timesheet.jar /app/app.jar
USER app
EXPOSE 8080
# Keep the heap modest so the JVM and PostgreSQL share a Pi comfortably.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=40 -XX:+UseSerialGC"
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
