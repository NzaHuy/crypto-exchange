plugins {
    id("crypto.spring-service-conventions")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    implementation(project(":common"))
    implementation(libs.findLibrary("fastutil").get())
    implementation(libs.findLibrary("spring-boot-starter-web").get())
    implementation(libs.findLibrary("spring-boot-starter-data-jpa").get())
    implementation(libs.findBundle("flyway").get())
    implementation(libs.findLibrary("datasource-micrometer-spring-boot").get())
    implementation(libs.findLibrary("uuid-creator").get())
    implementation(libs.findLibrary("spring-kafka").get())
    runtimeOnly(libs.findLibrary("postgresql").get())
    testImplementation("org.springframework.kafka:spring-kafka-test")
}

spotbugs {
    excludeFilter.set(file("spotbugs-exclude.xml"))
}
