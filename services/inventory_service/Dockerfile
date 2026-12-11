# syntax=docker/dockerfile:1
FROM eclipse-temurin:25.0.5.1_2-jdk-noble AS builder
WORKDIR /workspace

COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B dependency:go-offline

COPY src src
RUN ./mvnw -B package -DskipTests && mv target/inventory-service-*.jar target/app.jar

FROM eclipse-temurin:25.0.5.1_2-jre-noble
WORKDIR /app

ARG OTEL_AGENT_VERSION=2.34.0
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl ca-certificates \
    && curl -fsSL "https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v${OTEL_AGENT_VERSION}/opentelemetry-javaagent.jar" \
       -o /opt/opentelemetry-javaagent.jar \
    && chmod 0644 /opt/opentelemetry-javaagent.jar \
    && apt-get purge -y --auto-remove curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --gid 10001 appgroup \
    && useradd --uid 10001 --gid 10001 --no-create-home --shell /usr/sbin/nologin appuser

COPY --from=builder --chown=10001:10001 /workspace/target/app.jar /app/app.jar

USER 10001:10001

ENV JAVA_TOOL_OPTIONS="-javaagent:/opt/opentelemetry-javaagent.jar -XX:MaxRAMPercentage=75" \
    OTEL_SERVICE_NAME="inventory-service" \
    OTEL_METRICS_EXPORTER="none" \
    OTEL_LOGS_EXPORTER="none"

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
