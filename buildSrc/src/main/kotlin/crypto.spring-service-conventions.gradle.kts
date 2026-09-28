plugins {
    id("crypto.java-conventions")
    id("org.springframework.boot")
    id("io.spring.dependency-management")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    "implementation"(platform(libs.findLibrary("spring-boot-dependencies").get()))
    "implementation"(platform(libs.findLibrary("spring-cloud-dependencies").get()))
    "implementation"(libs.findLibrary("spring-boot-starter-actuator").get())
    "implementation"(libs.findLibrary("micrometer-registry-prometheus").get())
    "implementation"(libs.findLibrary("logstash-logback-encoder").get())
    "implementation"(libs.findLibrary("micrometer-tracing-bridge-otel").get())
    "implementation"(libs.findLibrary("opentelemetry-exporter-otlp").get())
    "testImplementation"(libs.findLibrary("spring-boot-starter-test").get())
    "testImplementation"(libs.findBundle("testcontainers").get())
}

tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    archiveFileName.set("${project.name}.jar")
}
