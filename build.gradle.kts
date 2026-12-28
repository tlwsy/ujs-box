plugins {
    base
    alias(libs.plugins.detekt)
    id("ujsbox.kmp.library") apply false
    alias(libs.plugins.skie) apply false
    alias(libs.plugins.sqldelight) apply false
    alias(libs.plugins.compose) apply false
    alias(libs.plugins.serialization) apply false
}

detekt {
    source.setFrom(fileTree(projectDir) {
        include("core/*/src/**/*.kt", "feature/*/src/**/*.kt", "school-auth/src/**/*.kt",
            "shared-umbrella/src/**/*.kt", "androidApp/src/**/*.kt")
    })
    config.setFrom(files("config/detekt/detekt.yml"))
    baseline.set(file("config/detekt/baseline.xml"))
    buildUponDefaultConfig = true
}

val verifyModuleBoundaries by tasks.registering {
    group = "verification"
    description = "Check declared dependencies across all source sets and plugin ownership."
    doLast {
        for (module in rootProject.subprojects) {
            val owner = module.path
            fun reject(reason: String): Nothing = throw GradleException("$owner: $reason")
            if (owner != ":shared-umbrella" && module.plugins.hasPlugin("co.touchlab.skie")) {
                reject("Only :shared-umbrella can apply SKIE")
            }
            for (configuration in module.configurations) {
                for (dep in configuration.dependencies) {
                    if (dep is ProjectDependency) {
                        val target = dep.path
                        // Android host tests reference the module under test.
                        if (target == owner && configuration.name.startsWith("androidHostTest")) continue
                        val core = target.startsWith(":core:")
                        val allowed = when {
                            owner.startsWith(":core:") -> core
                            owner == ":school-auth" -> core && target != ":core:ble"
                            owner in setOf(":feature:academic", ":feature:portal", ":feature:volunteer", ":feature:mail", ":feature:card") ->
                                target == ":school-auth" || (core && target != ":core:ble")
                            owner.startsWith(":feature:") -> core && (target != ":core:ble" || owner == ":feature:quzhi")
                            else -> true
                        }
                        if (!allowed) reject("${configuration.name} -> $target")
                    } else if (dep.name in setOf("material-icons-core", "material-icons-extended") ||
                        (dep.group == "androidx.security" && dep.name == "security-crypto")) {
                        reject("${configuration.name} contains forbidden ${dep.group}:${dep.name}")
                    }
                }
            }
        }
    }
}
tasks.check { dependsOn(verifyModuleBoundaries) }
