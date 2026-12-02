# Functional specification — recovery purchase continuity

## Observed gap and decision

`/login?resume=<flow>` restores an eligible original-tab purchase intent after CUSTOMER authentication. The “Olvidé mi contraseña” link currently drops `resume`; recovery's return link also omits it. A buyer who uses this route loses the selected product, variant and quantity. The purchase intent is an opaque, tab-local, 15-minute session record. This cut only restores navigation back from the recovery request screen. An emailed reset link may open in another tab/device or after expiry and has no correlation to that request.

## Acceptance criteria

1. From a valid PDP purchase intent, `/login` → `/recover` → “Volver a ingresar” in the original tab preserves only the validated flow reference. After accepted CUSTOMER login, the product detail rereads current price, stock and cart, restores exactly the selected variant and quantity without fallback, explains any current cart quantity N versus requested M, and asks for explicit SET confirmation. No cart PUT occurs during navigation, recovery or login. The original 15-minute TTL never restarts.
2. Emailed password-reset continuity is deferred to a separate correlation contract. The existing reset page still removes the token fragment before inspection, exposes the closed recovered-realm login intent, and never authenticates or adds to the cart automatically.
3. An absent, expired, malformed, replaced or previously completed flow returns to the normal login destination without a `resume` parameter. No raw input appears as a product, state, error or route. A USER recovery/login cannot resume a CUSTOMER purchase intent.
4. If a recovery email opens in another tab/device, recovery and login still work through the existing flow; no purchase selection is inferred. Copy does not claim it was restored.
5. Back/Forward, refresh and retry revalidate the reference against the current intent **within the original tab**. A stale reference never replaces a newly captured intent in that tab. Tabs are independent.
6. Keyboard and screen-reader users can identify the return action and restored selection; focus and live messages remain coherent. Mobile 320/390 px and desktop are covered.

## Non-goals

No server-side purchase-intent persistence, TTL extension, cross-tab/device sync, email token in query/storage, automatic cart mutation or shared USER/CUSTOMER identity. Reset-email continuation remains a separately gated future slice.

