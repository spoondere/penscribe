pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Onyx Boox pen SDK (fast ink on Boox tablets), only for that group.
        maven("https://repo.boox.com/repository/maven-public/") {
            content { includeGroup("com.onyx.android.sdk") }
        }
        // Some versions are only served over plain HTTP.
        maven("http://repo.boox.com/repository/maven-public/") {
            isAllowInsecureProtocol = true
            content { includeGroup("com.onyx.android.sdk") }
        }
    }
}

rootProject.name = "Penscribe"
include(":app")
