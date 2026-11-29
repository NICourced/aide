plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.kotlinSerialization)
}

kotlin { jvmToolchain(libs.versions.jvmTarget.get().toInt()) }

dependencies {
    // ChangePacket стоит в публичных сигнатурах фикстур — потребители видят его без
    // отдельной зависимости на домен.
    api(project(":domain"))

    // Настоящий LineDiffEngine живёт в host-core; фикстуры строят hunk'и через него,
    // а не через параллельную реализацию (T-1.55).
    implementation(project(":host-core"))

    // org.eclipse.jgit.api.Git возвращается из публичных функций createWorkingRepo/createEmptyRepo,
    // поэтому зависимость — api (AGENTS.md: тип в публичной сигнатуре → api).
    api(libs.jgit)

    // Артефакты пакетов пишутся доменным сериализатором в CBOR.
    implementation(libs.kotlinx.serialization.cbor)

    testImplementation(libs.kotlin.test)
}

tasks.test { useJUnitPlatform() }

/** Генерирует артефакты фикстур этапа в `${rootDir}/build/stage-fixtures`. */
tasks.register<JavaExec>("generateStageFixtures") {
    group = "fixtures"
    description = "Генерирует фикстуры этапа (T-1.55)"
    mainClass.set("dev.aide.fixtures.GenerateStageFixtures")
    classpath = sourceSets["main"].runtimeClasspath
    val outputDir = layout.projectDirectory.dir("../build/stage-fixtures")
    args(outputDir.asFile.absolutePath)
    outputs.dir(outputDir)
}
