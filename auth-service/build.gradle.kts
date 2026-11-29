plugins {
    id("crypto.spring-service-conventions")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    implementation(project(":common"))
    implementation(libs.findLibrary("spring-boot-starter-web").get())
    implementation(libs.findLibrary("spring-boot-starter-security").get())
    implementation(libs.findLibrary("spring-boot-starter-validation").get())
    implementation(libs.findLibrary("spring-boot-starter-data-jpa").get())
    implementation(libs.findLibrary("uuid-creator").get())
    implementation(libs.findBundle("flyway").get())
    implementation(libs.findBundle("jjwt").get())
    implementation(libs.findLibrary("datasource-micrometer-spring-boot").get())
    runtimeOnly(libs.findLibrary("postgresql").get())
    testImplementation(libs.findLibrary("spring-security-test").get())
}

spotbugs {
    excludeFilter.set(file("spotbugs-exclude.xml"))
}
