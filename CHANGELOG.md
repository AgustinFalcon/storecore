# Changelog

## [Unreleased]

### Added

- Add a bounded, pure R0A artifact consistency decoder and exact catalog identity index; external provenance authentication and runtime authority remain pending ([#590](https://github.com/AgustinFalcon/storecore/issues/590)).
- Add a bounded, pure ACL and role-reachability evaluator for R0A preparation, with malformed evidence returning Unknown; artifact reconciliation and runtime authority remain pending ([#588](https://github.com/AgustinFalcon/storecore/issues/588)).
- Capture raw pristine PostgreSQL 16 catalog evidence in a disposable hosted workflow, without granting R0A or runtime readiness ([#584](https://github.com/AgustinFalcon/storecore/issues/584)).
- Identify same-name variants by SKU in checkout summaries and keep long lines readable with enlarged text ([#556](https://github.com/AgustinFalcon/storecore/issues/556)).
- Present truthful SKU prices, positive offers, cart amounts and historical order totals with accessible responsive states ([#544](https://github.com/AgustinFalcon/storecore/issues/544)).
- Show the authenticated customer's private, read-only points wallet summary in checkout, with strict wire translation and session fencing ([#536](https://github.com/AgustinFalcon/storecore/issues/536)).

### Changed

- Document the unresolved forward migration allocation for R0, E33-L and CUSTOMER points/wallet without assigning SQL versions or changing runtime authority ([#592](https://github.com/AgustinFalcon/storecore/issues/592)).
- Define the offline R0A raw-catalog reconciliation contract while retaining all privilege, caller and historical upgrade gates as pending ([#586](https://github.com/AgustinFalcon/storecore/issues/586)).
- Define the PostgreSQL 16 catalog evidence contract for R0A while keeping runtime ownership and ACL proof pending ([#582](https://github.com/AgustinFalcon/storecore/issues/582)).
- Record published V56 and allocate forward migration ownership for V57 and V58 in the commercial coordination SDD ([#537](https://github.com/AgustinFalcon/storecore/issues/537)).
- Dispatch admin fulfillment per order with USER-session CSRF serialization, safe reconciliation, and accessible retry feedback ([#548](https://github.com/AgustinFalcon/storecore/issues/548)).

### Fixed

- Clear private CUSTOMER order snapshots at session loss and fence late list, detail and checkout-result reads before they can republish another actor's data ([#560](https://github.com/AgustinFalcon/storecore/issues/560)).
- Preserve an original-tab buyer's validated purchase selection when returning from the recovery request screen to CUSTOMER login, without an automatic cart write ([#552](https://github.com/AgustinFalcon/storecore/issues/552)).
- Preserve ARS cents in operator dashboard revenue and order queues without altering unavailable facts ([#557](https://github.com/AgustinFalcon/storecore/issues/557)).
- Require durable, proof-bound media-broker release and fail-closed reconciliation after cleanup ([#538](https://github.com/AgustinFalcon/storecore/issues/538)).
- Reject sealing another allocated job before mount or snapshot effects while broker admission is closed ([#550](https://github.com/AgustinFalcon/storecore/issues/550)).

## Unreleased — 2026-10-06

- Una única entrada visual `/login` para CUSTOMER y USER, preservando realms,
  cookies, CSRF, sesiones y permisos separados.
- Challenge dual opaco, one-use y de 120 segundos; home USER derivado de roles,
  rehidratación con generation fencing y logout aislado.
- Gate CI real PostgreSQL/Spring/Angular HTTPS/Chromium con 12/12 escenarios.
- Endpoints HTTP legacy conservados y no deprecados tras inventario; eventual
  retiro diferido en `TODO-043`.

No federa BlackStore ni autoriza deploy, release, fiscal/ARCA o carrier.

## Unreleased — 2026-09-22

Cierra el plan frontend UX y los residuales in-repo TASK-013, TODO-003 y TODO-041.

- Views Angular (DS-00…U-10) alineadas al pacto UX; favoritos fuera del chrome (TODO-036 diferido).
- Playwright + axe en pantallas públicas: `frontend` `npm run test:a11y` (CI Verify + `npm run verify`).
- Worker de inbox aplica solo después de refetch oficial; sin credenciales live, unconfigured deja `RECEIVED`.
- Runbook de flota: backup, restore y rollback.
- Worker: claim/refetch fuera del lock, PENDING no cierra el inbox, fallos ML aislados por fila.
- GET admin de órdenes exige `MANUAL_FULFILLMENT` READ.

- MP-LIVE-02A: política Kotlin pura de intentos/recovery (`MpCheckoutAttemptPolicy`). Sin wiring, DDL ni credenciales.
- MP-LIVE-02 documental: matriz de errores, identidad de webhook (validador oficial) y política de reversos/stock tardío, listas para Sol.
- MP-LIVE-03/04: carril Orders fail-closed (V4, firma oficial, inbox antes de ACK, GET por `providerOrderId`, `PAID_STOCK_REVIEW`). Checkout productivo entrega URL allowlisted; el worker ata el ID refetched y acredita con lock. Ruta V1 sin firma retirada. Doubles + wrapper oficial sin credenciales. Dual Grok 4.7 **APPROVED**; MP-LIVE-05 sigue NO-GO y el WIP no se archiva.
- Todo PR se mergea sólo tras dos reviews Grok 4.7 en paralelo (`.cursor/rules/pr-dual-grok-review.mdc`).

No autoriza release, tag, deploy, credenciales de vendor en CI, adapter POS/BlackStore ni fiscal/ARCA.
