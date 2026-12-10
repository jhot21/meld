plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    id("org.jetbrains.kotlin.plugin.parcelize")
    alias(libs.plugins.ksp)
}

// VERSION_NAME is the only version input. The code comes from the script CI also uses, so a local
// build given a release's name gets that release's code.
val envVersionName = providers.environmentVariable("VERSION_NAME").orNull?.takeIf { it.isNotBlank() }
val envVersionCode = envVersionName?.let { name ->
    val script = providers.exec {
        commandLine("bash", rootProject.file("scripts/release-version.sh").absolutePath, "v$name")
        isIgnoreExitValue = true
    }
    val output = script.standardOutput.asText.get()
    if (script.result.get().exitValue != 0) throw GradleException(output.trim())
    output.lineSequence().first { it.startsWith("code=") }.removePrefix("code=").toInt()
}

android {
    namespace = "me.jhot.meld"
    compileSdk = 35

    defaultConfig {
        applicationId = "me.jhot.meld"
        minSdk = 31
        targetSdk = 35
        versionCode = envVersionCode ?: 1
        versionName = envVersionName ?: "0.0.0-dev"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        // CI sets this so published debug APKs install over local ones. Unset, AGP uses its default.
        System.getenv("DEBUG_KEYSTORE")?.takeIf { it.isNotBlank() }?.let { path ->
            getByName("debug") { storeFile = file(path) }
        }

        create("release") {
            val ksPath = System.getenv("KEYSTORE_PATH")
            val ksPassword = System.getenv("KEYSTORE_PASSWORD")
            val alias = System.getenv("KEY_ALIAS")
            val keyPass = System.getenv("KEY_PASSWORD")
            if (ksPath != null && ksPassword != null && alias != null && keyPass != null) {
                storeFile = file(ksPath)
                storePassword = ksPassword
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            val ksPath = System.getenv("KEYSTORE_PATH")
            val ksPassword = System.getenv("KEYSTORE_PASSWORD")
            val alias = System.getenv("KEY_ALIAS")
            val keyPass = System.getenv("KEY_PASSWORD")
            if (ksPath != null && ksPassword != null && alias != null && keyPass != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    kotlinOptions {
        jvmTarget = "11"
    }

    buildFeatures {
        compose = true
        aidl = true
    }

    testOptions {
        unitTests {
            // Required because rikka.shizuku.Shizuku.<clinit> calls
            // IShizukuApplication$Stub (extends android.os.Binder) during class
            // initialization, which happens before mockkStatic can intercept it.
            // Without this flag, Binder.attachInterface() throws "not mocked".
            isReturnDefaultValues = true
        }
    }

    ksp {
        arg("room.schemaLocation", "$projectDir/schemas")
    }

    sourceSets {
        getByName("androidTest").assets.srcDirs("$projectDir/schemas")
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/LICENSE.md",
                "META-INF/LICENSE-notice.md",
            )
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)

    // Compose
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.navigation.compose)

    // Room
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // AppCompat
    implementation(libs.appcompat)

    // JSON + Tasker
    implementation(libs.gson)
    implementation(libs.tasker.plugin)

    // Shizuku
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)

    // Tests
    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.mockk.android)
    androidTestImplementation(libs.room.testing)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    debugImplementation(libs.compose.ui.tooling)
}
