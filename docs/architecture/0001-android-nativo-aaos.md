# ADR 0001 — App Android nativa (Kotlin + Compose) preparada para Android Auto y AAOS (Kia PV5)

- **Estado:** Aceptado
- **Fecha:** 2026-11-28
- **Nivel de arquitectura:** 2 (monorepo backend FastAPI + cliente móvil/coche Android multimódulo)

## Contexto

La app web (`src/web/`) queda congelada en producción como respaldo de escritorio. Todo el desarrollo de cliente se centra a partir de ahora en **Android nativo (Kotlin + Jetpack Compose)** consumiendo el backend existente en `https://electro.jualas.es` (REVE, NAP DGT, MOBI.E, Google Routes Eco VE, Google Places fiabilidad y telemetría multi-coche).

Además del teléfono, la aplicación debe soportar desde el primer día:
1. **Android Auto proyectado** (móvil conectado al coche).
2. **Android Automotive OS (AAOS) nativo** (p. ej. **Kia PV5 / Pleos Connect**), incluyendo lectura directa de telemetría del coche (`CarHardwareManager`: nivel de batería, autonomía, modelo) y envío opcional al backend (`POST /api/v1/private/telemetry/ingest`).

## Decisión

El cliente Android vive en `android/` dentro del monorepo `Electrolineras` dividido en **4 módulos Gradle** con frontera estricta:

```text
android/
├── core/        # Kotlin JVM puro (sin Android). Dominio, modelos, puertos y cliente HTTP REST.
├── car/         # Android Library (androidx.car.app). Pantallas de conducción + telemetría AAOS.
├── mobile/      # App Android teléfono (Jetpack Compose + Google Maps SDK + Android Auto proyectado).
└── automotive/  # App Android Automotive OS (instalación nativa en Kia PV5 / Pleos Connect).
```

### Regla de dependencias (verificada por máquina)

- `:core/domain` **no importa** `android.*`, `androidx.*`, `okhttp3.*`, `org.json.*` ni `core/data`.
- `:core/data` implementa las interfaces (`ElectrolinerasRepository`) definidas en `:core/domain`.
- `:car` depende únicamente de `:core` y `androidx.car.app`. Nunca depende de `:mobile` ni de Compose.
- `:mobile` depende de `:core` y `:car` (incluye el servicio proyectado de Android Auto).
- `:automotive` depende únicamente de `:core` y `:car`. **Nunca** depende de `:mobile` ni de Google Maps móvil.
- La frontera entre backend (`src/api`) y Android (`android/`) es exclusivamente el contrato HTTP REST de `electro.jualas.es`.

### Configuración y secretos

- Ninguna clave API ni token privado se commitea en código ni en Gradle.
- `MAPS_API_KEY` (restringida en Google Cloud a `Maps SDK for Android` + paquete + SHA-1) se lee desde `android/local.properties` (ignorado en git) o variable de entorno `MAPS_API_KEY`.
- La URL base por defecto apunta a `https://electro.jualas.es` y es sobrescribible en `local.properties` (`ELECTRO_API_BASE_URL`).

## Verificación

- Test de arquitectura automático en `android/core/src/test/kotlin/.../ArchitectureTest.kt`.
- Compilación y tests de todos los módulos con `./gradlew :core:test :car:testDebugUnitTest :mobile:assembleDebug :automotive:assembleDebug`.
