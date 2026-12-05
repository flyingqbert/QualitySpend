plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ktor)
    application
}

group = "com.qualityspend"
version = "0.1.0"

kotlin {
    jvmToolchain(21)
}

application {
    mainClass.set("com.qualityspend.ApplicationKt")
}

dependencies {
    implementation(project(":shared"))

    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.auth)
    implementation(libs.ktor.server.auth.jwt)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.server.call.logging)
    implementation(libs.ktor.server.cors)
    implementation(libs.ktor.serialization.json)

    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)
    implementation(libs.ktor.client.content.negotiation)

    implementation(libs.coroutines.core)
    implementation(libs.postgres)
    // Cloud Run reaches Cloud SQL through it: DATABASE_URL=jdbc:postgresql:///qualityspend?cloudSqlInstance=…&socketFactory=com.google.cloud.sql.postgres.SocketFactory
    runtimeOnly(libs.cloud.sql.postgres.socket.factory)
    implementation(libs.hikari)
    implementation(libs.flyway.core)
    implementation(libs.flyway.postgres)
    implementation(libs.logback)

    testImplementation(kotlin("test"))
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.ktor.client.mock)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}

// Run from the repo root so the server finds the .env file there.
tasks.named<JavaExec>("run") {
    workingDir = rootDir
}

tasks.test {
    useJUnitPlatform()
    // Tests run against a real Postgres. `docker compose up -d db` starts one locally.
    environment(
        "TEST_DATABASE_URL",
        System.getenv("TEST_DATABASE_URL") ?: "jdbc:postgresql://localhost:5432/qualityspend_test",
    )
    environment("TEST_DATABASE_USER", System.getenv("TEST_DATABASE_USER") ?: "qualityspend")
    environment("TEST_DATABASE_PASSWORD", System.getenv("TEST_DATABASE_PASSWORD") ?: "qualityspend")
}

// OpenAPI 3.1 spec for the web/iOS clients, from routes/ApiSpec.kt and the shared DTOs. OpenApiSpecTest fails when the
// checked-in file is out of date.
tasks.register<JavaExec>("openApi") {
    group = "documentation"
    description = "Regenerates api/openapi.yaml"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.qualityspend.openapi.OpenApiKt")
    args(rootProject.file("api/openapi.yaml").absolutePath)
}

tasks.test {
    val spec = rootProject.file("api/openapi.yaml")
    inputs.file(spec).withPropertyName("openApiSpec").optional()
    systemProperty("openapi.spec", spec.absolutePath)
}
