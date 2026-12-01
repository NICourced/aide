package dev.aide.domain.relation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Граф импортов как единственный валидатор связей между файлами (T-1.26). */
class ImportRelationsTest {

    @Test
    fun `точный импорт Kotlin создаёт связь`() {
        val changed = listOf("src/x/y/Used.kt")
        val tracked = mapOf(
            "src/x/y/Used.kt" to "package x.y\n",
            "src/a/Importer.kt" to "package a\nimport x.y.Used\n",
        )

        val relations = importRelations(changed, tracked)

        assertEquals(listOf("src/a/Importer.kt"), relations["src/x/y/Used.kt"])
    }

    @Test
    fun `wildcard импорт Kotlin создаёт связь`() {
        val changed = listOf("src/x/y/Used.kt")
        val tracked = mapOf(
            "src/x/y/Used.kt" to "package x.y\n",
            "src/a/Importer.kt" to "package a\nimport x.y.*\n",
        )

        val relations = importRelations(changed, tracked)

        assertEquals(listOf("src/a/Importer.kt"), relations["src/x/y/Used.kt"])
    }

    @Test
    fun `внешний импорт не создаёт связи`() {
        val changed = listOf("src/x/y/Used.kt")
        val tracked = mapOf(
            "src/x/y/Used.kt" to "package x.y\n",
            "src/a/Importer.kt" to "package a\nimport java.util.List\n",
        )

        val relations = importRelations(changed, tracked)

        assertTrue(relations["src/x/y/Used.kt"].isNullOrEmpty())
    }

    @Test
    fun `относительный импорт TypeScript с двумя точками создаёт связь`() {
        val changed = listOf("src/a/c/Bar.ts")
        val tracked = mapOf(
            "src/a/b/Foo.ts" to "import { bar } from '../c/Bar'\n",
            "src/a/c/Bar.ts" to "export const bar = 1\n",
        )

        val relations = importRelations(changed, tracked)

        assertEquals(listOf("src/a/b/Foo.ts"), relations["src/a/c/Bar.ts"])
    }

    @Test
    fun `package импорт Dart разрешается в lib`() {
        val changed = listOf("lib/x/y.dart")
        val tracked = mapOf(
            "lib/a/b.dart" to "import 'package:foo/x/y.dart';\n",
            "lib/x/y.dart" to "class Y {}\n",
        )

        val relations = importRelations(changed, tracked)

        assertEquals(listOf("lib/a/b.dart"), relations["lib/x/y.dart"])
    }

    @Test
    fun `TypeScript перебирает расширения`() {
        val changed = listOf("src/a/Bar.ts")
        val tracked = mapOf(
            "src/a/Foo.ts" to "import { bar } from './Bar'\n",
            "src/a/Bar.ts" to "export const bar = 1\n",
        )

        val relations = importRelations(changed, tracked)

        assertEquals(listOf("src/a/Foo.ts"), relations["src/a/Bar.ts"])
    }

    @Test
    fun `TypeScript разрешает относительный импорт в index файл`() {
        val changed = listOf("src/a/dir/index.ts")
        val tracked = mapOf(
            "src/a/Foo.ts" to "import { x } from './dir'\n",
            "src/a/dir/index.ts" to "export const x = 1\n",
        )

        val relations = importRelations(changed, tracked)

        assertEquals(listOf("src/a/Foo.ts"), relations["src/a/dir/index.ts"])
    }

    @Test
    fun `файлы из пакета изменений исключаются из связей`() {
        val changed = listOf("src/a/A.kt", "src/b/B.kt")
        val tracked = mapOf(
            "src/a/A.kt" to "package a\n",
            "src/b/B.kt" to "package b\nimport a.A\n",
        )

        val relations = importRelations(changed, tracked)

        assertTrue(relations["src/a/A.kt"].isNullOrEmpty())
    }

    @Test
    fun `пустой результат — пустой список`() {
        val changed = listOf("src/a/A.kt")
        val tracked = mapOf(
            "src/a/A.kt" to "package a\n",
            "src/b/B.kt" to "package b\n",
        )

        val relations = importRelations(changed, tracked)

        assertEquals(emptyList<String>(), relations["src/a/A.kt"])
    }

    @Test
    fun `выход за корень дерева не даёт связи`() {
        val changed = listOf("Target.kt")
        val tracked = mapOf(
            "Target.kt" to "class Target\n",
            "src/a/Foo.ts" to "import { t } from '../../../../Target'\n",
        )

        val relations = importRelations(changed, tracked)

        assertEquals(emptyList<String>(), relations["Target.kt"])
    }

    @Test
    fun `связи отсортированы и ограничены 20`() {
        val changed = listOf("src/x/Used.kt")
        val tracked = mutableMapOf("src/x/Used.kt" to "package x\n")
        repeat(25) { index ->
            val path = "src/a/Importer%02d.kt".format(index)
            tracked[path] = "package a$index\nimport x.Used\n"
        }

        val relations = importRelations(changed, tracked)

        val expected = tracked.keys
            .filter { it != "src/x/Used.kt" }
            .sorted()
            .take(20)
        assertEquals(expected, relations["src/x/Used.kt"])
        assertEquals(20, relations["src/x/Used.kt"]?.size)
    }
}
