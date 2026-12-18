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
        maven("https://jitpack.io") {
            content {
                includeGroup("com.github.PhilJay")
            }
        }
    }
}

rootProject.name = "FOT"

include(":app")
include(":benchmark")

include(":core:common")
include(":core:model")
include(":core:charts")
include(":core:indicators")
include(":core:strategy")
include(":core:marketdata")
include(":core:intelligence")
include(":core:autonomous")
include(":core:p23")
include(":services:gateway")
include(":core:fixtures")
include(":core:designsystem")
include(":core:database")
include(":core:network")
include(":core:security")
include(":feature:dashboard")
include(":feature:workspace")
include(":feature:marketwatch")
include(":feature:intelligence")
include(":feature:research")
include(":feature:virtual")
include(":feature:settings")
include(":feature:autonomous")
include(":spike:chartbench")
