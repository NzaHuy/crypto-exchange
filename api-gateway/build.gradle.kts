plugins {
    id("crypto.spring-service-conventions")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    implementation(project(":common"))
    implementation(libs.findLibrary("spring-cloud-starter-gateway").get())
    implementation(libs.findLibrary("spring-boot-starter-data-redis").get())
    implementation(libs.findLibrary("micrometer-context-propagation").get())
    implementation(libs.findBundle("jjwt").get())
    implementation(libs.findLibrary("spring-kafka").get())
    implementation(libs.findLibrary("scalar-webflux").get())
    testImplementation(libs.findLibrary("wiremock").get())
    testImplementation(libs.findLibrary("testcontainers").get())
    testImplementation(libs.findLibrary("testcontainers-junit-jupiter").get())
}

tasks.withType<Test>().configureEach {
    // Disable Kafka listener auto-startup across tests by default; GatewayBroadcastIT opts in.
    systemProperty("spring.kafka.listener.auto-startup", "false")
    // Prevent host shell API_DOCS_ENABLED exports from leaking into deterministic fail-closed tests.
    environment.remove("API_DOCS_ENABLED")
}

spotbugs {
    excludeFilter.set(file("spotbugs-exclude.xml"))
}
