# Privacidad de pedidos al cambiar la sesión CUSTOMER

WIP del 2 de diciembre de 2026. Base revisada de master `30bacf6c`. Prioridad P1. Especificación y plan recibieron GO de dos revisores independientes. Implementación y pruebas locales completadas; cierre alojado y merge pendientes.

En esa base CustomerOrdersStore y CustomerOrderDetailStore publican resultados del GET sin observar cambios de autoridad. Ambos conservan información mientras sigue montada la pantalla. El segundo también sirve el resultado de checkout. El cierre de sesión es asíncrono y la navegación posterior deja una ventana visible antes de la respuesta del servidor.

Alcance: stores productivos de pedidos CUSTOMER, las presentaciones de listado, detalle y resultado de checkout, sus pruebas y evidencia en navegador. Se conservan contratos HTTP, autorización backend, navegación, DEMO, operaciones de pago y comportamiento USER. Ver los dos contratos, plan.md y execution.md en este directorio.
