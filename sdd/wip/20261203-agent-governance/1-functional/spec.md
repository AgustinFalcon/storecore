# Reglas persistentes de desarrollo — StoreCore

## Motivo

La coordinación de ramas, migraciones y PRs reveló que una validación local puede confundirse con un gate hospedado, un tipo cerrado del frontend puede carecer de paridad backend/DB y una migración puede parecer libre sin reserva vigente. Estas reglas hacen explícita la obligación futura sin declarar resueltos los hallazgos actuales.

## Criterios de aceptación

- GOV-01: todo agente recibe desde `AGENTS.md` el índice portable de reglas de migración, dominio, seguridad y PR.
- GOV-02: no se modifica una migración publicada; una nueva versión se asigna por el registro SDD activo y se prueba también con rol runtime y upgrade con datos.
- GOV-03: todos los conjuntos finitos del dominio usan tipos cerrados con `Unknown` y traductor único; se revisa paridad frontend/backend/DB.
- GOV-04: las fronteras de identidad, sesión, ownership, privilegios y conectores siguen cerradas hasta sus gates propios.
- GOV-05: cada recibo de PR distingue SHA exactos, modelo solicitado de runtime observable, pruebas sintéticas/locales/reales/hospedadas y estados de jobs.

Fuera de alcance: cambiar SQL/código, conceder GO, aprobar un PR actual, activar servicios o convertir documentación en gate automático de CI.
