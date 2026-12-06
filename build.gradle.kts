// Top-level build file where you can add configuration options common to all sub-projects/modules.
buildscript {
    configurations.configureEach {
        resolutionStrategy.eachDependency {
            when ("${requested.group}:${requested.name}") {
                "com.google.guava:guava" -> useVersion("33.7.2-jre")
                "org.bouncycastle:bcprov-jdk18on",
                "org.bouncycastle:bcpkix-jdk18on",
                "org.bouncycastle:bctls-jdk18on",
                "org.bouncycastle:bcutil-jdk18on",
                -> useVersion("1.85")
                "ch.qos.logback:logback-core",
                "ch.qos.logback:logback-classic",
                -> useVersion("1.5.34")
                "org.bitbucket.b_c:jose4j" -> useVersion("0.9.6")
                "org.jdom:jdom2" -> useVersion("2.0.6.1")
                "org.apache.commons:commons-lang3" -> useVersion("3.18.0")
                "org.apache.httpcomponents:httpclient" -> useVersion("4.5.14")
            }
        }
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.detekt)
    alias(libs.plugins.room) apply false
}

val cpd: Configuration = configurations.create("cpd")

dependencies {
    cpd(libs.pmd.cli)
    cpd(libs.pmd.kotlin)
}

detekt {
    buildUponDefaultConfig.set(true)
    allRules.set(false)
    parallel.set(true)
    config.setFrom(files("config/detekt/detekt.yml"))
    baseline.set(file("config/detekt/baseline.xml"))
    source.setFrom(
        files(
            "app/src/main/java",
            "core/model/src/main/kotlin",
            "core/database/src/main/kotlin",
            "core/preferences/src/main/kotlin",
            "core/ui/src/main/kotlin",
            "capability/bpx1/src/main/kotlin",
            "capability/reminders/src/main/kotlin",
            "feature/onboarding/src/main/kotlin",
        ),
    )
}

tasks.register<JavaExec>("cpdCheck") {
    group = "verification"
    description = "Runs PMD Copy/Paste Detector (CPD) across all Kotlin main sources."
    classpath = cpd
    mainClass.set("net.sourceforge.pmd.cli.PmdCli")
    val cpdSourceDirs = listOf(
        "app/src/main/java",
        "core/model/src/main/kotlin",
        "core/database/src/main/kotlin",
        "core/preferences/src/main/kotlin",
        "core/ui/src/main/kotlin",
        "capability/reminders/src/main/kotlin",
        "feature/onboarding/src/main/kotlin",
    )
    args = buildList {
        add("cpd")
        add("--language")
        add("kotlin")
        add("--minimum-tokens")
        add("160")
        add("--format")
        add("text")
        add("--ignore-identifiers")
        add("--ignore-literals")
        for (dir in cpdSourceDirs) {
            add("--dir")
            add(file(dir).absolutePath)
        }
    }
}

allprojects {
    fun ConfigurationContainer.enforcePatchedTransitiveDependencies() {
        configureEach {
            resolutionStrategy.eachDependency {
                when ("${requested.group}:${requested.name}") {
                    "com.google.guava:guava" -> {
                        val current = requested.version.orEmpty()
                        useVersion(if (current.endsWith("-android")) "33.7.2-android" else "33.7.2-jre")
                    }
                    "org.bouncycastle:bcprov-jdk18on",
                    "org.bouncycastle:bcpkix-jdk18on",
                    "org.bouncycastle:bctls-jdk18on",
                    "org.bouncycastle:bcutil-jdk18on",
                    -> useVersion("1.85")
                    "ch.qos.logback:logback-core",
                    "ch.qos.logback:logback-classic",
                    -> useVersion("1.5.34")
                    "org.bitbucket.b_c:jose4j" -> useVersion("0.9.6")
                    "org.jdom:jdom2" -> useVersion("2.0.6.1")
                    "org.apache.commons:commons-lang3" -> useVersion("3.18.0")
                    "org.apache.httpcomponents:httpclient" -> useVersion("4.5.14")
                }
            }
        }
    }

    buildscript.configurations.enforcePatchedTransitiveDependencies()
    configurations.enforcePatchedTransitiveDependencies()
}
