# Diseño técnico — reglas persistentes

`AGENTS.md` es la entrada portable. Cuatro `.cursor/rules/*.mdc` con `alwaysApply: true` contienen una responsabilidad cada una: migraciones, dominio, seguridad y review. La regla de review existente se extiende sin duplicarla. `sdd/PATTERNS.md` documenta la relación entre convenciones y gates concretos.

La regla de migración compara contra el blob publicado en `origin/master`, no sólo contra un checkout del branch. La reserva de versión se consulta en el registro SDD vigente al momento de trabajar; no se fija un número global. Las pruebas PostgreSQL 16 cubren instalación limpia, upgrade con datos, Flyway y rol runtime; si no se ejecutan, el recibo registra el gate pendiente.

El traductor `fromWire` vive en el borde; `Unknown` no se convierte en permiso ni etiqueta del wire. Los casos nuevos se cotejan con HTTP y `CHECK` DB. Las reglas de seguridad preservan CUSTOMER/USER y el límite externo de BlackStore. Las reglas de review piden evidencia, no simulan un job ni una identidad de modelo que la plataforma no expone.
