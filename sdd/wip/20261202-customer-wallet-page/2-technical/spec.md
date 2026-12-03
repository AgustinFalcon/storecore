# Diseño técnico

Container → View → ComponentStore → ManageCustomerLoyaltyUseCase.wallet → CustomerLoyaltyHttpRepository.wallet → walletFromWire. Una sola traducción wire existente; error tipado para distinguir contrato inválido. Sin endpoint nuevo, storage ni comando.

Fence local sigue #561: identidad CUSTOMER + authenticationEpoch + revisión monotónica, AccessCoordinator y AccessMutationFence; rota cancelación antes de reset y cancela anterior luego de limpiar. Admisión y publicación verifican autoridad viva. Destroy cancela transporte. La vista recibe snapshot coherente y usa clases cerradas con constructor privado/fromWire Unknown.

Pruebas unitarias contrato/estado/store con sujetos y transporte HTTP; Playwright productivo con transporte sintético controlado (no backend real), responsive, foco, axe, cero mutaciones wallet, logout retenido y no reaparición. Sin evidencia externa de homologación.

Review follow-up: la pérdida de actor con contexto CUSTOMER previamente admitido resuelve SignIn. empty(authority) produce Denied para SignIn. La cancelación del fence permanece inmediata y no depende de recibir el error después de authInterceptor. View ofrece acción routerLink al destino cerrado CustomerLoyalty. Integración real authInterceptor+HttpTestingController+repository/use case/store/container/view cubre 401 wallet y de otra lectura CUSTOMER con snapshot ya visible. Se prueba que no vuelve a salir GET sin autoridad. Importes tienen token semántico strong, nowrap y tamaño acotado dentro de grid adaptativo; Playwright mide número de rects y ancho del contenido a 390/1440.
