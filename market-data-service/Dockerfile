# syntax=docker/dockerfile:1
FROM eclipse-temurin:21-jdk-jammy AS builder
WORKDIR /workspace

# Copy Gradle build environment
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle/ gradle/
COPY buildSrc/ buildSrc/
COPY common/ common/

ARG SERVICE=market-data-service
COPY ${SERVICE}/ ${SERVICE}/

# Compile bootJar with BuildKit cache mount for fast builds
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew :${SERVICE}:bootJar --no-daemon -x test -x spotlessCheck -x checkstyleMain -x spotbugsMain

# Extract Spring Boot layers
RUN java -Djarmode=tools -jar ${SERVICE}/build/libs/${SERVICE}.jar extract --layers --launcher --destination /workspace/extracted

FROM eclipse-temurin:21-jre-jammy
WORKDIR /workspace
RUN groupadd -r spring && useradd -r -g spring spring
USER spring:spring

COPY --from=builder /workspace/extracted/dependencies/ ./
COPY --from=builder /workspace/extracted/spring-boot-loader/ ./
COPY --from=builder /workspace/extracted/snapshot-dependencies/ ./
COPY --from=builder /workspace/extracted/application/ ./

EXPOSE 8084
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
