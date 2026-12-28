plugins {
    id("com.android.application")
    kotlin("android")
}

android {
    namespace = "world.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "io.github.hiweny.world"
        minSdk = 24
        targetSdk = 34
        versionCode = 31
        versionName = "0.21.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources.excludes += setOf("META-INF/*.kotlin_module")
    }
}

dependencies {
    implementation(project(":core"))
}