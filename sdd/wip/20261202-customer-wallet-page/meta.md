# CUSTOMER wallet read-only — PCC-016 partial

WIP narrow para issue #571, rebasado sobre master `f9b165da36ad32a413f895992caad1144cd9df1c` tras #561. Autorización del coordinador: implementar únicamente wallet CUSTOMER read-only. Estado partial, revisión/CI/promoción pendientes. No cierra PCC-016.

GO local para este subcorte; NO-GO movimientos, historial/ledger, ADMIN, canjes, ajuste manual, activación E3, proveedores y despliegue. Sin merge hasta revisión y CI de la base final.

Seguimiento de reviews sobre daadd280: corregidos UX P2 (saldo informativo/cotización), UX P3 (Int64 sin quiebres) y Security P2 (401 interceptor con SignIn/Denied y login accionable). La corrección posterior del binding PSD `/customer/loyalty` tiene dos revisiones independientes aprobadas sobre `cee35c6e`; evidencia y validación local en execution.md. CI alojado y base final pendientes.
