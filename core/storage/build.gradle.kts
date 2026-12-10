plugins {
    id("ujsbox.kmp.library")
    alias(libs.plugins.sqldelight)
}

kotlin.sourceSets {
    getByName("commonMain").dependencies {
        implementation(libs.sql.coroutines.extensions)
    }
    getByName("androidMain").dependencies {
        implementation(libs.sql.android.driver)
    }
    maybeCreate("iosMain").dependencies {
        implementation(libs.sql.native.driver)
    }
    maybeCreate("androidHostTest").dependencies {
        implementation(libs.sql.sqlite.driver)
    }
}

sqldelight { databases { create("UjsBoxCache") { packageName.set("com.ujsbox.core.storage.db") } } }
