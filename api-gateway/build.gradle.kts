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
    testImplementation(libs.findLibrary("wiremock").get())
    testImplementation(libs.findLibrary("testcontainers").get())
    testImplementation(libs.findLibrary("testcontainers-junit-jupiter").get())
}

spotbugs {
    excludeFilter.set(file("spotbugs-exclude.xml"))
}
