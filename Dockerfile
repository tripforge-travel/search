# The platform's service image. CI builds the jar first (mvn verify), then this.
ARG JAVA_VERSION=21
FROM eclipse-temurin:${JAVA_VERSION}-jre
ARG GIT_COMMIT=""
ARG GIT_SOURCE=""
LABEL org.opencontainers.image.revision="${GIT_COMMIT}" \
      org.opencontainers.image.source="${GIT_SOURCE}"
WORKDIR /app
ARG PYROSCOPE_VERSION=0.16.0
ADD https://github.com/grafana/pyroscope-java/releases/download/v${PYROSCOPE_VERSION}/pyroscope.jar /app/pyroscope.jar
ARG OTEL_VERSION=2.9.0
ADD https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v${OTEL_VERSION}/opentelemetry-javaagent.jar /app/opentelemetry-javaagent.jar
COPY target/app.jar /app/app.jar
EXPOSE 8080
# JAVA_TOOL_OPTIONS (heap, agents) is set by the chart.
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
