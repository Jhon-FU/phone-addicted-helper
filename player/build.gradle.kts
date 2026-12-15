plugins { alias(libs.plugins.android) }

android {
    namespace = "io.github.jhonfu.testplayer"
    compileSdk = 37
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "io.github.jhonfu.testplayer"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// A separate package for the device test lab. It never ships in a release variant.
androidComponents.beforeVariants(androidComponents.selector().withBuildType("release")) { it.enable = false }
