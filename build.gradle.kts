import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    base
    alias(libs.plugins.spring.boot) apply false
    alias(libs.plugins.protobuf) apply false
    alias(libs.plugins.spotless)
    alias(libs.plugins.owasp.dependencycheck)
}

allprojects {
    group = "com.learninge"
    version = providers.gradleProperty("releaseVersion").getOrElse("0.1.0")
}

// Modules whose tests start a MongoDB container run one at a time: several containers starting at
// once overload Docker Desktop and Testcontainers then fails to connect.
abstract class MongoContainers : BuildService<BuildServiceParameters.None>

val mongoContainers =
    gradle.sharedServices.registerIfAbsent("mongoContainers", MongoContainers::class) {
        maxParallelUsages = 1
    }
val mongoModules = setOf("content", "gamification", "insight", "all-in-one")

subprojects {
    apply(plugin = "java-library")
    apply(plugin = "jacoco")

    extensions.configure<JavaPluginExtension> {
        toolchain { languageVersion = JavaLanguageVersion.of(21) }
    }

    extensions.configure<JacocoPluginExtension> {
        toolVersion = rootProject.libs.versions.jacoco.get()
    }

    dependencies {
        val bom = platform(rootProject.libs.spring.boot.bom)
        add("api", bom)
        add("compileOnly", bom)
        add("testImplementation", bom)
        add("testRuntimeOnly", rootProject.libs.junit.platform.launcher)
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.release = 21
        options.compilerArgs.add("-parameters")
        if (project.name != "proto") {
            options.compilerArgs.addAll(listOf("-Xlint:all,-processing,-serial,-classfile", "-Werror"))
        }
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        if (project.name in mongoModules) usesService(mongoContainers)
        // Test không bao giờ gửi webhook thật, kể cả khi máy dev có đặt biến này.
        environment("ALERT_WEBHOOK_URL", "")
        environment("NOTIFY_WEBHOOK_URL", "")
        testLogging {
            events("failed", "skipped")
            exceptionFormat = TestExceptionFormat.FULL
        }
    }

    // Reproducible jars: same sources, same bytes.
    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }

    tasks.named<JacocoReport>("jacocoTestReport") {
        dependsOn(tasks.named("test"))
        reports { xml.required = true }
    }

    // NFR-M2: business rules (the pure `domain` packages) keep at least 80% branch coverage.
    val coverage = tasks.named<JacocoCoverageVerification>("jacocoTestCoverageVerification") {
        dependsOn(tasks.named("test"))
        violationRules {
            rule {
                element = "PACKAGE"
                includes = listOf("com.learninge.server.*.domain")
                limit {
                    counter = "BRANCH"
                    minimum = "0.80".toBigDecimal()
                }
            }
        }
    }
    tasks.named("check") { dependsOn(coverage) }
}

repositories { mavenCentral() }

spotless {
    java {
        target("*/src/**/*.java")
        // Layout follows IntelliJ IDEA's default formatter (see .editorconfig); this only guards the basics.
        removeUnusedImports()
        leadingTabsToSpaces(4)
        trimTrailingWhitespace()
        endWithNewline()
    }
}

dependencyCheck {
    failBuildOnCVSS = 7.0f
    failOnError = true
    suppressionFile = "config/dependency-check-suppression.xml"
    nvd { apiKey = System.getenv("NVD_API_KEY") ?: "" }
}
