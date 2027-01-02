plugins {
    id("crypto.spring-service-conventions")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    implementation(project(":common"))
    implementation(project(":openapi-common"))
    implementation(libs.findLibrary("spring-boot-starter-web").get())
    implementation(libs.findLibrary("spring-boot-starter-data-jpa").get())
    implementation(libs.findLibrary("spring-boot-starter-data-redis").get())
    implementation(libs.findBundle("flyway").get())
    implementation(libs.findLibrary("spring-kafka").get())
    implementation(libs.findLibrary("micrometer-context-propagation").get())
    implementation(libs.findLibrary("datasource-micrometer-spring-boot").get())
    runtimeOnly(libs.findLibrary("postgresql").get())
    testImplementation(libs.findLibrary("okhttp-mockwebserver").get())
}
