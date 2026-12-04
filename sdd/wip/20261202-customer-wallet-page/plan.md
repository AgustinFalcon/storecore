# Plan

1. Congelar este WIP antes de código (AC1–AC5).
2. Tipos, error de contrato y store/fence; pruebas unitarias de traducción y autoridad/reentrancia.
3. Ruta guardada, destino cerrado, enlace y view responsive con refresh.
4. Playwright con transporte controlado para estados y privacidad; correr arquitectura, lint, tests y build.
5. Registrar evidencia local y SHA; revisión/CI/base final coordinadas por root. Mantener PCC-016 partial y NO-GO movimientos/ADMIN.
6. PENDIENTE AC1 / NO-GO: coordinar amendment de asignación exclusivo con R0/E33-L y #572/#540 según [diseño técnico](2-technical/spec.md#asignación-pendiente-y-dependencias--2026-12-04). #531 conserva V58 para E33-L; V58 R0 → V59 E33-L → V60 wallet es una propuesta no aprobada, con V60 sin asignar. No reservar V59/V60/V61 ni escribir SQL mientras falte esa decisión revisada y fusionada.
7. PENDIENTE, sin GO de implementación: tras asignación y predecesores publicados/verificados, migración forward del CHECK y extensión del único traductor backend cerrado. V20 y demás SQL publicado inmutables, sin grants nuevos; respetar gates R0 de censo/ownership/runtime aprobados.
8. PENDIENTE: pruebas path/wire/realm, PG16 limpio y upgrade sembrado, login simple/challenge dual con persistencia/replay/cookies/CSRF y browser real; archivos y criterios concretos en diseño técnico. No afirmar destino conservado ni mergear #572 hasta evidencia, dos reviews y Verify sobre base final. PCC-016 permanece partial y abierto; movimientos/ADMIN NO-GO.
