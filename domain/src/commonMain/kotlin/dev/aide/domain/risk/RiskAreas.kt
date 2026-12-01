package dev.aide.domain.risk

import dev.aide.domain.HunkRisk

/**
 * Детерминированная классификация пути по областям риска § 5.2.3.
 *
 * Чистая функция: результат зависит только от строки пути. Регистр имени файла
 * и разделители не влияют на результат. [HunkRisk.DEFAULT_BEHAVIOR] по пути
 * не определяется — это подсказка модели.
 */
fun riskAreasOf(path: String): Set<HunkRisk> = buildSet {
    val normalized = path.replace('\\', '/').lowercase()
    val fileName = normalized.substringAfterLast('/')
    val segments = normalized.split('/').filter { it.isNotEmpty() }
    if (touchesPublicApi(fileName)) add(HunkRisk.PUBLIC_API)
    if (touchesDatabaseSchema(fileName, segments)) add(HunkRisk.DATABASE_SCHEMA)
    if (touchesPermissionsOrSecrets(fileName, segments)) add(HunkRisk.PERMISSIONS)
}

private fun touchesPublicApi(fileName: String): Boolean =
    fileName.endsWith(".proto") ||
        fileName.endsWith(".graphql") ||
        fileName.endsWith(".graphqls") ||
        fileName.startsWith("openapi") ||
        fileName.startsWith("swagger")

private fun touchesDatabaseSchema(fileName: String, segments: List<String>): Boolean =
    fileName.endsWith(".sql") ||
        fileName.endsWith(".sq") ||
        fileName.endsWith(".sqm") ||
        segments.any { it == "migration" || it == "migrations" }

private fun touchesPermissionsOrSecrets(fileName: String, segments: List<String>): Boolean =
    fileName.startsWith(".env") ||
        fileName.endsWith(".pem") ||
        fileName.endsWith(".key") ||
        fileName.endsWith(".p12") ||
        fileName.endsWith(".keystore") ||
        fileName.contains("secret") ||
        fileName.contains("credential") ||
        segments.any { it == "permissions" }
