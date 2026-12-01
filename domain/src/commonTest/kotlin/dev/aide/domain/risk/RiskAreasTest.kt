package dev.aide.domain.risk

import dev.aide.domain.HunkRisk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Детерминированная классификация путей по областям риска (T-1.26). */
class RiskAreasTest {

    @Test
    fun `proto файл относится к публичному API`() {
        assertEquals(setOf(HunkRisk.PUBLIC_API), riskAreasOf("src/api/service.proto"))
    }

    @Test
    fun `graphql файл относится к публичному API`() {
        assertEquals(setOf(HunkRisk.PUBLIC_API), riskAreasOf("src/api/schema.graphql"))
    }

    @Test
    fun `openapi файл относится к публичному API`() {
        assertEquals(setOf(HunkRisk.PUBLIC_API), riskAreasOf("openapi.yaml"))
    }

    @Test
    fun `sql файл относится к схеме базы данных`() {
        assertEquals(setOf(HunkRisk.DATABASE_SCHEMA), riskAreasOf("db/migration/001.sql"))
    }

    @Test
    fun `sqm файл относится к схеме базы данных`() {
        assertEquals(setOf(HunkRisk.DATABASE_SCHEMA), riskAreasOf("db/schema/001.sqm"))
    }

    @Test
    fun `migrations в пути относится к схеме базы данных`() {
        assertEquals(setOf(HunkRisk.DATABASE_SCHEMA), riskAreasOf("migrations/002.json"))
    }

    @Test
    fun `env файл относится к правам и секретам`() {
        assertEquals(setOf(HunkRisk.PERMISSIONS), riskAreasOf("config/.env.local"))
    }

    @Test
    fun `pem файл относится к правам и секретам`() {
        assertEquals(setOf(HunkRisk.PERMISSIONS), riskAreasOf("secrets/key.pem"))
    }

    @Test
    fun `permissions в пути относится к правам и секретам`() {
        assertEquals(setOf(HunkRisk.PERMISSIONS), riskAreasOf("permissions/roles.json"))
    }

    @Test
    fun `обычный исходник не имеет рисков`() {
        assertTrue(riskAreasOf("src/main/App.kt").isEmpty())
    }

    @Test
    fun `регистр и обратные слэши нормализуются`() {
        assertEquals(setOf(HunkRisk.PUBLIC_API), riskAreasOf("SRC\\\\API\\\\SERVICE.PROTO"))
    }

    @Test
    fun `DEFAULT_BEHAVIOR по пути не возникает`() {
        assertTrue(HunkRisk.DEFAULT_BEHAVIOR !in riskAreasOf("src/main/Defaults.kt"))
    }
}
