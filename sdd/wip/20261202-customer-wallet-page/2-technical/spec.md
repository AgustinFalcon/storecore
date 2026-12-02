# Diseño técnico

Container → View → ComponentStore → ManageCustomerLoyaltyUseCase.wallet → CustomerLoyaltyHttpRepository.wallet → walletFromWire. Una sola traducción wire existente; error tipado para distinguir contrato inválido. Sin endpoint nuevo, storage ni comando.

Fence local sigue #561: identidad CUSTOMER + authenticationEpoch + revisión monotónica, AccessCoordinator y AccessMutationFence; rota cancelación antes de reset y cancela anterior luego de limpiar. Admisión y publicación verifican autoridad viva. Destroy cancela transporte. La vista recibe snapshot coherente y usa clases cerradas con constructor privado/fromWire Unknown.

Pruebas unitarias contrato/estado/store con sujetos y transporte HTTP; Playwright productivo con transporte sintético controlado (no backend real), responsive, foco, axe, cero mutaciones wallet, logout retenido y no reaparición. Sin evidencia externa de homologación.
