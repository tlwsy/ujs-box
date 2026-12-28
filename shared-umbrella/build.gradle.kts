plugins {
    id("ujsbox.kmp.library")
    alias(libs.plugins.skie)
    alias(libs.plugins.serialization)
}

kotlin.sourceSets {
    maybeCreate("androidHostTest").dependencies {
        implementation(libs.sql.sqlite.driver)
        implementation(libs.ktor.client.mock)
    }
    getByName("commonMain").dependencies {
        api(project(":core:common"))
        api(project(":core:network"))
        api(project(":core:storage"))
        api(project(":core:ble"))
        api(project(":school-auth"))
        api(project(":feature:academic"))
        api(project(":feature:portal"))
        api(project(":feature:card"))
        api(project(":feature:volunteer"))
        api(project(":feature:mail"))
        api(project(":feature:pangguai"))
        api(project(":feature:quzhi"))
        api(project(":feature:bus"))
        api(project(":feature:library"))
        api(project(":feature:parcel"))
        api(project(":feature:feedback"))
        api(libs.lifecycle.viewmodel)
        implementation(libs.serialization.json)
    }
}

kotlin.targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget>().configureEach {
    binaries.framework {
        baseName = "UJSBoxShared"
        isStatic = true
        export(project(":core:common"))
        export(project(":core:network"))
        export(project(":core:storage"))
        export(project(":core:ble"))
        export(project(":school-auth"))
        export(project(":feature:academic"))
        export(project(":feature:portal"))
        export(project(":feature:card"))
        export(project(":feature:volunteer"))
        export(project(":feature:mail"))
        export(project(":feature:pangguai"))
        export(project(":feature:quzhi"))
        export(project(":feature:bus"))
        export(project(":feature:library"))
        export(project(":feature:parcel"))
        export(project(":feature:feedback"))
        export(libs.lifecycle.viewmodel)
    }
}
