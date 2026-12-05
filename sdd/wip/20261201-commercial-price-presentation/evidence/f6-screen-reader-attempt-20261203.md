# F6 · intento de lector de pantalla real · 2026-12-03

La persona usuaria autorizó ejecutar NVDA temporalmente para comprobar la secuencia de variantes A → B → precio desconocido. Se descargó NVDA 2026.3.1 desde NV Access; Authenticode resultó `Valid`, firmante `NV Access Limited`, SHA-256 `6F80A5B0CA720A7D0D314B5BE212F37388BBE81A1107AC3298C1821A1CD3F052`.

NVDA se inició, pero la herramienta de interacción de escritorio agotó el tiempo al consultar el estado de la ventana. No se abrió Speech Viewer ni se obtuvo transcripción o registro audible. Se cerró NVDA con su opción oficial de salida; se comprobó que no quedara proceso y se retiró el ejecutable temporal tras verificar su ruta dentro de `work/`. No se instaló ni dejó un servicio permanente.

**Resultado: F6 sigue NO-GO.** Las pruebas DOM/axe/foco existentes no acreditan el anuncio audible único. Un siguiente intento requiere lector de pantalla real, secuencia con foco en el selector y transcripción/audio correlacionados; se debe registrar versión, SHA de producto, precio de B y mensaje de indisponibilidad, y detener todos los recursos al terminar. Windows 10 de este equipo no ofrece una vía de transcripción de Narrator confirmada en la documentación consultada; Speech Viewer de NVDA sigue siendo la opción prevista. No se afirma que la prueba haya pasado.
