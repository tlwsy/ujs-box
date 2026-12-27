plugins {
    id("com.android.application")
    alias(libs.plugins.compose)
}

android {
    namespace = "com.ujsbox.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.ujsbox.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.4.0"
        val feedbackRelayUrl = (project.findProperty("FEEDBACK_RELAY_URL") as? String)
            ?: System.getenv("FEEDBACK_RELAY_URL")
            ?: ""
        val escapedRelayUrl = feedbackRelayUrl
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "FEEDBACK_RELAY_URL", "\"$escapedRelayUrl\"")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.inputs.dir(project.file("src/test/snapshots"))
            it.outputs.dir(project.layout.buildDirectory.dir("reports/ui-snapshots"))
            it.systemProperty(
                "ujsbox.recordSnapshots",
                System.getProperty("ujsbox.recordSnapshots") ?: "false",
            )
            it.systemProperty(
                "ujsbox.snapshotDir",
                project.file("src/test/snapshots").absolutePath,
            )
            it.systemProperty(
                "ujsbox.snapshotReportDir",
                project.layout.buildDirectory.dir("reports/ui-snapshots").get().asFile.absolutePath,
            )
        }
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":shared-umbrella"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.activity.compose)
    implementation(libs.androidx.webkit)
    implementation(libs.alipay)
    implementation(libs.maplibre.android)
    implementation(libs.okhttp)
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    implementation(libs.zxing.core)

    debugImplementation(platform(libs.compose.bom))
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.espresso.core)
    testImplementation(libs.sql.sqlite.driver)
    testImplementation(libs.ktor.client.mock)
}
