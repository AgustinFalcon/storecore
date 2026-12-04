# CUSTOMER wallet read-only — PCC-016 partial

WIP narrow para issue #571, rebasado sobre master `f9b165da36ad32a413f895992caad1144cd9df1c` tras #561. Autorización del coordinador: implementar únicamente wallet CUSTOMER read-only. Estado partial, revisión/CI/promoción pendientes. No cierra PCC-016.

El GO local histórico cubrió la página CUSTOMER read-only y su transporte sintético. AC1 y la promoción de #572 permanecen NO-GO: falta retorno de login real, asignación forward revisada y sus gates. PCC-016 sigue partial y abierto. NO-GO movimientos, historial/ledger, ADMIN, canjes, ajuste manual, activación E3, proveedores y despliegue. Sin merge hasta revisión y CI de la base final.

Seguimiento de reviews sobre daadd280: corregidos UX P2 (saldo informativo/cotización), UX P3 (Int64 sin quiebres) y Security P2 (401 interceptor con SignIn/Denied y login accionable). La corrección posterior del binding PSD `/customer/loyalty` tiene dos revisiones independientes aprobadas sobre `cee35c6e`; evidencia y validación local en execution.md. CI alojado y base final pendientes.

Amendment documental 2026-12-04: coordinación consultada en master `4d703ee1f6f036c09cc147040a06f1c560f50dbc`, sin rebase de código en este corte. #531 mantiene V58 E33-L; la alternativa R0 V58/E33-L V59/wallet V60 sigue propuesta no aprobada y wallet sin asignar. Se retira la sugerencia obsoleta de V59 y se documentan gates y pruebas en `2-technical/spec.md` y `plan.md`, sin reservar V60/V61 ni autorizar SQL.
