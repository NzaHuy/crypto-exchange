rootProject.name = "crypto-exchange"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
    }
}

include(
    "common",
    "openapi-common",
    "api-gateway",
    "auth-service",
    "trading-service",
    "wallet-service",
    "market-data-service",
)
