plugins {
    id("com.android.application")
    alias(libs.plugins.compose)
}

fun setting(name: String): String? = providers.gradleProperty(name)
    .orElse(providers.environmentVariable(name)).orNull?.takeIf { it.isNotBlank() }

android {
    namespace = "com.ujsbox.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ujsbox.app"
        minSdk = 26
        targetSdk = 36
        versionCode = setting("UJSBOX_VERSION_CODE")?.toInt() ?: 1
        versionName = setting("UJSBOX_VERSION_NAME") ?: "0.5.0"
        for (key in listOf("FEEDBACK_RELAY_URL", "REMOTE_CONFIG_URL", "UPDATE_FEED_URL")) {
            val value = setting(key).orEmpty().trim()
            require(value.none { it.isISOControl() }) { "Invalid $key" }
            val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
            buildConfigField("String", key, "\"$escaped\"")
        }
    }

    val releaseSigning = setting("ANDROID_RELEASE_KEYSTORE_PATH")?.let { path ->
        signingConfigs.create("release") {
            storeFile = rootProject.file(path)
            storePassword = requireNotNull(setting("ANDROID_RELEASE_STORE_PASSWORD"))
            keyAlias = requireNotNull(setting("ANDROID_RELEASE_KEY_ALIAS"))
            keyPassword = requireNotNull(setting("ANDROID_RELEASE_KEY_PASSWORD"))
        }
    }
    buildTypes {
        release {
            signingConfig = releaseSigning
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    lint {
        lintConfig = file("lint.xml")
        abortOnError = true
        checkReleaseBuilds = true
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
    // Newer Android variants require compileSdk 37, including transitive requests.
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
