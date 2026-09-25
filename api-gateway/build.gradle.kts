plugins {
    id("crypto.spring-service-conventions")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    implementation(project(":common"))
    implementation(libs.findLibrary("spring-cloud-starter-gateway").get())
    implementation(libs.findLibrary("micrometer-registry-prometheus").get())
    implementation(libs.findLibrary("micrometer-context-propagation").get())
    testImplementation(libs.findLibrary("wiremock").get())
}
