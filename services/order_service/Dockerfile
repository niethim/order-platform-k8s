# syntax=docker/dockerfile:1

FROM eclipse-temurin:25.0.5.1_2-jdk-noble AS builder
WORKDIR /workspace

ARG OTEL_AGENT_VERSION=2.34.0
RUN apt-get update && apt-get install -y --no-install-recommends curl ca-certificates \
    && rm -rf /var/lib/apt/lists/* \
    && curl -fsSL -o /workspace/opentelemetry-javaagent.jar \
       "https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v${OTEL_AGENT_VERSION}/opentelemetry-javaagent.jar"

COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B dependency:go-offline

COPY src src
RUN ./mvnw -B -DskipTests package && mv target/order-service-*.jar target/app.jar

FROM eclipse-temurin:25.0.5.1_2-jre-noble
WORKDIR /app

RUN groupadd --gid 10001 app \
    && useradd --uid 10001 --gid 10001 --create-home --shell /sbin/nologin app

COPY --from=builder /workspace/target/app.jar /app/app.jar
COPY --from=builder /workspace/opentelemetry-javaagent.jar /app/opentelemetry-javaagent.jar
RUN chown -R 10001:10001 /app

USER 10001:10001
ENV OTEL_SERVICE_NAME=order-service
ENV OTEL_TRACES_EXPORTER="otlp"
ENV OTEL_METRICS_EXPORTER="none"
ENV OTEL_LOGS_EXPORTER="none"
EXPOSE 8080

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-javaagent:/app/opentelemetry-javaagent.jar", "-jar", "/app/app.jar"]
