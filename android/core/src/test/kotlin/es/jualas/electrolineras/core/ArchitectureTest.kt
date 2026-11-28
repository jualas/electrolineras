package es.jualas.electrolineras.core

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Test de arquitectura (ADR 0001): garantiza que la capa `domain` de `:core`
 * permanece 100 % Kotlin puro sin dependencias de Android, HTTP, JSON ni `data`.
 */
class ArchitectureTest {

    private val forbiddenImports = listOf(
        "import android.",
        "import androidx.",
        "import okhttp3.",
        "import org.json.",
        "import es.jualas.electrolineras.core.data.",
    )

    @Test
    fun domainLayerHasNoFrameworkOrDataImports() {
        val domainDir = File("src/main/kotlin/es/jualas/electrolineras/core/domain")
        assertTrue("Directorio domain no encontrado: ${domainDir.absolutePath}", domainDir.isDirectory)

        val violations = mutableListOf<String>()
        domainDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                file.readLines().forEachIndexed { idx, line ->
                    val trimmed = line.trim()
                    for (forbidden in forbiddenImports) {
                        if (trimmed.startsWith(forbidden)) {
                            violations.add("${file.name}:${idx + 1} -> $trimmed")
                        }
                    }
                }
            }

        assertTrue(
            "Violación de regla de dependencias en domain:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }
}
