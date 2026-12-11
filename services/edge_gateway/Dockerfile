# syntax=docker/dockerfile:1.7
FROM eclipse-temurin:25.0.5.1_2-jdk-noble AS builder

ARG OTEL_AGENT_VERSION=2.34.0

WORKDIR /workspace

COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B dependency:go-offline

COPY src src
RUN ./mvnw -B package -DskipTests \
    && cp target/*.jar /workspace/app.jar \
    && curl -fsSL "https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v${OTEL_AGENT_VERSION}/opentelemetry-javaagent.jar" \
       -o /workspace/opentelemetry-javaagent.jar

FROM eclipse-temurin:25.0.5.1_2-jre-noble

WORKDIR /app

RUN groupadd --gid 10001 appgroup \
    && useradd --uid 10001 --gid 10001 --shell /usr/sbin/nologin --no-create-home appuser

COPY --from=builder --chown=10001:10001 /workspace/app.jar /app/app.jar
COPY --from=builder --chown=10001:10001 /workspace/opentelemetry-javaagent.jar /app/opentelemetry-javaagent.jar

USER 10001:10001

ENV OTEL_SERVICE_NAME=edge-gateway \
    OTEL_METRICS_EXPORTER=none \
    OTEL_LOGS_EXPORTER=none \
    JAVA_TOOL_OPTIONS="-javaagent:/app/opentelemetry-javaagent.jar"

EXPOSE 8080

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
