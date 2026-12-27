# syntax=docker/dockerfile:1
FROM maven:3-eclipse-temurin-17 AS build
WORKDIR /workspace
COPY pom.xml ./
COPY src/ ./src/
RUN --mount=type=cache,target=/root/.m2/repository \
    mvn --batch-mode --no-transfer-progress verify

FROM eclipse-temurin:17-jre-jammy AS runtime
RUN groupadd --gid 10001 promptgate \
    && useradd --uid 10001 --gid 10001 --create-home --shell /usr/sbin/nologin promptgate
WORKDIR /app
COPY --from=build /workspace/target/promptgate-*.jar /app/promptgate.jar
USER 10001:10001
# Override the bare JAR's loopback listener only inside the container.
ENV SERVER_ADDRESS=0.0.0.0
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=45s --retries=5 \
    CMD curl -fsS --max-time 4 http://127.0.0.1:8080/api/health > /dev/null || exit 1
ENTRYPOINT ["java", "-jar", "/app/promptgate.jar"]
