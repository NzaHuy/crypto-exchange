plugins {
    id("crypto.library-conventions")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    implementation(platform(libs.findLibrary("spring-boot-dependencies").get()))
    compileOnly(platform(libs.findLibrary("spring-boot-dependencies").get()))
    testImplementation(platform(libs.findLibrary("spring-boot-dependencies").get()))

    api(project(":common"))
    api(libs.findLibrary("swagger-annotations-jakarta").get())

    implementation(libs.findLibrary("springdoc-openapi-starter-webmvc-api").get())
    compileOnly(libs.findLibrary("spring-boot-starter-web").get())
    compileOnly(libs.findLibrary("spring-boot-starter-security").get())

    testImplementation(libs.findLibrary("spring-boot-starter-web").get())
    testImplementation(libs.findLibrary("spring-boot-starter-security").get())
    testImplementation(libs.findLibrary("spring-boot-starter-test").get())
    testImplementation(libs.findLibrary("spring-boot-starter-validation").get())
    testImplementation(libs.findLibrary("spring-security-test").get())
}
