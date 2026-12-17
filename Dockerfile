# syntax=docker/dockerfile:1.6
#
# Один Dockerfile на все три сервиса:
#   docker build --build-arg MODULE=orders-service -t vyshmarket/orders .
# docker-compose подставляет MODULE для каждого сервиса.

# ---------- 1. Сборка ----------
FROM eclipse-temurin:21-jdk AS builder
WORKDIR /workspace

# Сначала wrapper и файлы сборки — слой кэшируется между сервисами
COPY gradle gradle
COPY gradlew gradlew.bat settings.gradle build.gradle ./
RUN chmod +x gradlew && ./gradlew --no-daemon --version

COPY gateway gateway
COPY orders-service orders-service
COPY payments-service payments-service

RUN ./gradlew --no-daemon --parallel \
    :gateway:bootJar :orders-service:bootJar :payments-service:bootJar

# ---------- 2. Runtime ----------
FROM eclipse-temurin:21-jre-alpine AS runtime

# curl нужен для HEALTHCHECK
RUN apk add --no-cache curl tzdata \
 && addgroup -S app && adduser -S app -G app

ARG MODULE
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+UseContainerSupport"

WORKDIR /app
COPY --from=builder /workspace/${MODULE}/build/libs/${MODULE}.jar /app/app.jar

# Права раздаём ОТ ROOT, и только потом переключаемся на app.
# Каталога /data нет: сервисы stateless, состояние в PostgreSQL.
RUN chown -R app:app /app
USER app

EXPOSE 8080 8081 8082

HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=5 \
  CMD curl -fsS "http://localhost:${SERVER_PORT:-8080}/actuator/health" || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]