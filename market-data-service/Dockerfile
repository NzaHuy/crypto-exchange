# Microservice Dockerfile: kept per-service for independent JVM tuning and container isolation.
# Usage:
#   From service dir: docker build -t market-data-service .
#   From repo root:   docker build -t market-data-service market-data-service
FROM eclipse-temurin:21-jre-jammy AS builder
WORKDIR /builder
ARG JAR_FILE=build/libs/market-data-service.jar
COPY ${JAR_FILE} app.jar
RUN java -Djarmode=tools -jar app.jar extract --layers --launcher --destination extracted

FROM eclipse-temurin:21-jre-jammy
WORKDIR /workspace
RUN groupadd -r spring && useradd -r -g spring spring
USER spring:spring
COPY --from=builder /builder/extracted/dependencies/ ./
COPY --from=builder /builder/extracted/spring-boot-loader/ ./
COPY --from=builder /builder/extracted/snapshot-dependencies/ ./
COPY --from=builder /builder/extracted/application/ ./
EXPOSE 8084
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
