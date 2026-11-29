package dev.aide.fixtures

import java.io.File

/** Точка входа задачи Gradle `generateStageFixtures`. */
object GenerateStageFixtures {

    @JvmStatic
    fun main(args: Array<String>) {
        val outDir = File(args.firstOrNull() ?: error("укажите выходной каталог первым аргументом"))
        StageFixtures.generateAll(outDir)
    }
}
