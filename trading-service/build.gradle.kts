plugins {
    id("crypto.spring-service-conventions")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    implementation(project(":common"))
    implementation(libs.findLibrary("spring-boot-starter-web").get())
}
