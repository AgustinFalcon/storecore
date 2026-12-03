# Diseño técnico

Container → View → ComponentStore → ManageCustomerLoyaltyUseCase.wallet → CustomerLoyaltyHttpRepository.wallet → walletFromWire. Una sola traducción wire existente; error tipado para distinguir contrato inválido. Sin endpoint nuevo, storage ni comando.

Fence local sigue #561: identidad CUSTOMER + authenticationEpoch + revisión monotónica, AccessCoordinator y AccessMutationFence; rota cancelación antes de reset y cancela anterior luego de limpiar. Admisión y publicación verifican autoridad viva. Destroy cancela transporte. La vista recibe snapshot coherente y usa clases cerradas con constructor privado/fromWire Unknown.

Pruebas unitarias contrato/estado/store con sujetos y transporte HTTP; Playwright productivo con transporte sintético controlado (no backend real), responsive, foco, axe, cero mutaciones wallet, logout retenido y no reaparición. Sin evidencia externa de homologación.

Review follow-up: la pérdida de actor con contexto CUSTOMER previamente admitido resuelve SignIn. empty(authority) produce Denied para SignIn. La cancelación del fence permanece inmediata y no depende de recibir el error después de authInterceptor. View ofrece acción routerLink al destino cerrado CustomerLoyalty. Integración real authInterceptor+HttpTestingController+repository/use case/store/container/view cubre 401 wallet y de otra lectura CUSTOMER con snapshot ya visible. Se prueba que no vuelve a salir GET sin autoridad. Importes tienen token semántico strong, nowrap y tamaño acotado dentro de grid adaptativo; Playwright mide número de rects y ancho del contenido a 390/1440.

## Amendment pendiente — retorno de login al wallet

El frontend reconoce `CustomerLoyalty` y `/customer/loyalty`, pero `UnifiedAccess.ReturnDestination` no reconoce ese wire/path y el CHECK publicado en V20 lo rechaza. Una modificación aislada del enum rompería la persistencia del challenge. V20 es inmutable. El corte necesita un nuevo traductor backend y una migración forward que agregue `CUSTOMER_LOYALTY` sin quitar las alternativas existentes, además de paridad frontend/backend/DB.

V58 está comprometida para el primer contrato E33-L en el registro de coordinación; este WIP no reserva V59 ni autoriza SQL. Tras publicar V58, proponer V59 por amendment revisado o coordinar una reasignación explícita antes de escribir la migración. Tests requeridos: path/wire exactos y USER→HOME, login simple y challenge dual con persistencia real, replay/cookie/CSRF, instalación PG16 limpia y upgrade con datos, Flyway validate y rol runtime; browser contra backend real. El Playwright sintético de wallet no acredita ese retorno.
