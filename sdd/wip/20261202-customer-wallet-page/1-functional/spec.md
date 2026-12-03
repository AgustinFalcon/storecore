# Contrato funcional

AC1: /customer/loyalty exige CUSTOMER activo y dispone de enlace Puntos desde cuenta. Login debe conservar destino cerrado tanto en ingreso CUSTOMER simple como en selección dual. Un ingreso USER hacia esa ruta termina en HOME. Este criterio está pendiente: el backend vigente traduce el destino a HOME.
AC2: presenta disponibles, retenidos y próximo vencimiento sólo desde wallet admitida. Identificadores/revisión/recovery no son contenido de pantalla. Cero disponible se distingue de error y acceso denegado.
AC3: estados cerrados Idle/Loading/Ready/Empty/Denied/Unavailable/Unknown con etiqueta y regla en el tipo. Refresh explícito, foco conservado, región accesible y sin overflow a 390/1440.
AC4: cambios actor/época/contexto/revocación limpian sincrónicamente datos; cancelan solicitudes y descartan éxito/error tardíos. No persiste browser ni infiere autorización de saldo.
AC5: reutiliza GET existente y traductor estricto; payload inválido/versión desconocida/recovery no cero falla Unknown sin datos crudos. 401/403 denied; otros errores unavailable con copy estático.

PCC-016 partial. NO-GO movimientos y ADMIN: no existe contrato aprobado para expandir este subcorte.

Corrección de review: el saldo es informativo; su uso depende de cotización/condiciones en checkout. AC5 401 real: al limpiar actor el fence publica autoridad SignIn y phase Denied, elimina datos sincrónicamente y ofrece login con retorno CUSTOMER_LOYALTY. 403 conserva Denied y acción login. Saldos Int64 completos permanecen en una sola línea a 390/1440.
