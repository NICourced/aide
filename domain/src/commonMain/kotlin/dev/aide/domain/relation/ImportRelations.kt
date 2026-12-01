package dev.aide.domain.relation

/**
 * Чистый граф импортов по отслеживаемым исходникам проекта.
 *
 * Вход: пути изменённых файлов и карта «путь → содержимое» всех отслеживаемых
 * исходников. Выход: для каждого изменённого пути — отсортированный список
 * файлов, которые его импортируют. Файлы из самого пакета изменений исключены,
 * максимум 20 имён. Это единственный валидатор связей; T-4.20 использует его же.
 */
fun importRelations(
    changedPaths: List<String>,
    trackedSources: Map<String, String>,
): Map<String, List<String>> {
    val changedSet = changedPaths.toSet()
    val importers = changedPaths.associateWith { mutableSetOf<String>() }
    val packageIndex = buildPackageIndex(trackedSources)

    trackedSources.forEach { (importerPath, content) ->
        if (importerPath in changedSet) return@forEach
        val resolved = resolveImports(importerPath, content, packageIndex, trackedSources)
        resolved.intersect(changedSet).forEach { changedPath ->
            importers[changedPath]?.add(importerPath)
        }
    }

    return changedPaths.associateWith { path ->
        importers[path]?.sorted()?.take(MAX_RELATED_FILES) ?: emptyList()
    }
}

private fun buildPackageIndex(sources: Map<String, String>): Map<String, List<String>> {
    val index = mutableMapOf<String, MutableList<String>>()
    sources.forEach { (path, content) ->
        if (isKotlinJava(path)) {
            val packageName = parsePackage(content)
            if (packageName != null) {
                index.getOrPut(packageName) { mutableListOf() } += path
            }
        }
    }
    return index
}

private fun resolveImports(
    importerPath: String,
    content: String,
    packageIndex: Map<String, List<String>>,
    trackedSources: Map<String, String>,
): Set<String> = buildSet {
    if (isKotlinJava(importerPath)) {
        parseKotlinJavaImports(content).forEach { import ->
            addAll(resolveKotlinJavaImport(import, packageIndex))
        }
    }
    if (isPathBased(importerPath)) {
        parsePathImports(content).forEach { import ->
            resolvePathImport(importerPath, import, trackedSources)?.let { add(it) }
        }
    }
}

private fun resolveKotlinJavaImport(
    import: KotlinJavaImport,
    packageIndex: Map<String, List<String>>,
): Set<String> = when (import) {
    is KotlinJavaImport.Exact -> {
        val packageName = import.name.substringBeforeLast(".", "")
        val className = import.name.substringAfterLast(".")
        if (packageName.isEmpty()) {
            emptySet()
        } else {
            packageIndex[packageName]
                ?.filter { path -> importableName(path) == className }
                ?.toSet()
                ?: emptySet()
        }
    }
    is KotlinJavaImport.Wildcard -> packageIndex[import.packageName]?.toSet() ?: emptySet()
}

private fun resolvePathImport(
    importerPath: String,
    importPath: String,
    trackedSources: Map<String, String>,
): String? {
    val baseDir = importerPath.substringBeforeLast("/", "")
    val resolved = resolveImportPath(baseDir, importPath) ?: return null
    val candidates = when {
        isDart(importerPath) -> dartCandidates(resolved)
        isTypeScriptJavaScript(importerPath) -> tsJsCandidates(resolved)
        else -> emptyList()
    }
    return candidates.firstOrNull { it in trackedSources }
}

private fun resolveImportPath(baseDir: String, importPath: String): String? = when {
    importPath.startsWith(PACKAGE_SCHEME) -> {
        val relative = importPath.removePrefix(PACKAGE_SCHEME).substringAfter("/", "")
        if (relative.isEmpty()) null else "lib/$relative"
    }
    importPath.startsWith(".") -> normalizeRelativePath(baseDir, importPath)
    else -> null
}

private fun dartCandidates(base: String): List<String> =
    if (base.endsWith(".dart")) listOf(base) else listOf("$base.dart")

private fun tsJsCandidates(base: String): List<String> {
    val extensions = listOf(".ts", ".tsx", ".js", ".jsx")
    val direct = extensions.map { "$base$it" }
    val index = extensions.map { "$base/index$it" }
    return if (base.hasAnyExtension(extensions)) listOf(base) + direct + index else direct + index
}

private fun String.hasAnyExtension(extensions: List<String>): Boolean =
    extensions.any { endsWith(it) }

private fun normalizeRelativePath(baseDir: String, relative: String): String? {
    val parts = mutableListOf<String>()
    if (baseDir.isNotEmpty()) {
        baseDir.split('/').filterTo(parts) { it.isNotEmpty() }
    }
    relative.split('/').forEach { segment ->
        when {
            segment.isEmpty() || segment == "." -> Unit
            segment == ".." -> {
                if (parts.isEmpty()) return null
                parts.removeAt(parts.lastIndex)
            }
            else -> parts.add(segment)
        }
    }
    return parts.joinToString("/")
}

private fun importableName(path: String): String =
    path.substringAfterLast('/').substringBeforeLast('.')

private fun isKotlinJava(path: String): Boolean =
    path.endsWith(".kt") || path.endsWith(".kts") || path.endsWith(".java")

private fun isPathBased(path: String): Boolean =
    isDart(path) || isTypeScriptJavaScript(path)

private fun isDart(path: String): Boolean = path.endsWith(".dart")

private fun isTypeScriptJavaScript(path: String): Boolean =
    path.endsWith(".ts") || path.endsWith(".tsx") ||
        path.endsWith(".js") || path.endsWith(".jsx")

private sealed interface KotlinJavaImport {
    data class Exact(val name: String) : KotlinJavaImport
    data class Wildcard(val packageName: String) : KotlinJavaImport
}

private val PACKAGE_REGEX = Regex(
    """^\s*package\s+([a-zA-Z_][a-zA-Z0-9_]*(?:\.[a-zA-Z_][a-zA-Z0-9_]*)*)\s*;?\s*$$""",
)
private val EXACT_IMPORT_REGEX = Regex(
    """^\s*import\s+([a-zA-Z_][a-zA-Z0-9_]*(?:\.[a-zA-Z_][a-zA-Z0-9_]*)*)\s*;?\s*$$""",
)
private val WILDCARD_IMPORT_REGEX = Regex(
    """^\s*import\s+([a-zA-Z_][a-zA-Z0-9_]*(?:\.[a-zA-Z_][a-zA-Z0-9_]*)*)\.\*\s*;?\s*$$""",
)
private val PATH_IMPORT_REGEX = Regex(
    """(?:import|export)\s+(?:[\s\S]*?\s+from\s+)?['\"]([^'\"]+)['\"]\s*;?""",
)
private val REQUIRE_REGEX = Regex("""require\s*\(\s*['\"]([^'\"]+)['\"]\s*\)""")
private const val PACKAGE_SCHEME = "package:"
private const val MAX_RELATED_FILES = 20

private fun parsePackage(content: String): String? =
    content.lineSequence().mapNotNull { PACKAGE_REGEX.matchEntire(it)?.groupValues?.get(1) }.firstOrNull()

private fun parseKotlinJavaImports(content: String): List<KotlinJavaImport> = buildList {
    content.lineSequence().forEach { line ->
        EXACT_IMPORT_REGEX.matchEntire(line)?.groupValues?.get(1)?.let { add(KotlinJavaImport.Exact(it)) }
        WILDCARD_IMPORT_REGEX.matchEntire(line)?.groupValues?.get(1)?.let { add(KotlinJavaImport.Wildcard(it)) }
    }
}

private fun parsePathImports(content: String): List<String> = buildList {
    PATH_IMPORT_REGEX.findAll(content).forEach { add(it.groupValues[1]) }
    REQUIRE_REGEX.findAll(content).forEach { add(it.groupValues[1]) }
}
