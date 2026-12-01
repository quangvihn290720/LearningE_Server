plugins { alias(libs.plugins.spring.boot) }

dependencies {
    implementation(project(":common"))
    implementation(project(":content"))
    implementation(libs.spring.boot.starter.webflux)
    implementation(libs.jackson.databind)

    testImplementation(libs.spring.boot.starter.test)
}

springBoot { mainClass = "com.learninge.server.admin.AdminApplication" }

tasks.test { systemProperty("content.dir", rootProject.file("content-data").path) }
