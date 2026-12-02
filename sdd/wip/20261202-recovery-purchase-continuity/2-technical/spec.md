# Technical specification — recovery purchase continuity

## Existing boundaries

- `PurchaseIntent.fromWire` is the sole translator for the closed local intent; `Unknown` fails closed. `PurchaseIntentCoordinator.continuationForCustomer` checks flow ID, expiry, terminal status and current stored identity.
- `ReturnDestination.fromWire` closes return paths. `ContinueCustomerPurchaseIntentPolicy.route` admits only accepted CUSTOMER with Home/Catalog destination.
- Recovery token is fragment-only and `PasswordResetComponent` strips it before inspection. `AuthenticateRecoveredRealm` is a distinct closed intent; it does not confer a session.

## Proposed flow

1. Login passes only its coordinator-validated `resume` reference to the recovery request link. `RecoveryComponent` parses the query once through the existing purchase-intent policy, never copies arbitrary query text, and includes it only when building the return-login link. The destination remains the closed `ReturnDestination`.
2. The return action revalidates the flow against the current purchase intent in the **same tab**. `LoginStore` independently validates again and retains sole navigation authority after accepted CUSTOMER identity. `ReturnDestination.Cart`/`Checkout` retain their existing precedence and do not route to a PDP. Dual-context USER selection never resumes a CUSTOMER flow.
3. No new storage marker or state type is needed: the existing closed purchase-intent and return-destination types are the authority. `RecoveryViewComponent` receives only a validated reference. `PasswordResetComponent`, recovery HTTP, token handling and reset links remain unchanged. Emailed reset continuity requires a separate approved correlation contract.
4. Invalid, expired, terminal, replaced or unreadable storage values fail closed without an unvalidated continuation URL. A newer flow in the same tab supersedes an older one. The existing 15-minute TTL is unchanged and tabs are independent. No token/credential is copied into query, storage, logs or analytics.

## Tests and rollout

- RED/GREEN unit tests for the existing closed translator, expiry/replacement/terminal/USER decisions, return-link construction and absence of an extra storage marker.
- Browser scenario: PDP chooses non-default variant + quantity, recovery request roundtrip, accepted CUSTOMER login, PDP rereads fresh price/stock/cart, exact selection and N→M explanation, zero cart PUT before explicit SET confirmation. Cover malformed/expired/replaced reference, unreadable storage, USER dual-context selection, Cart/Checkout precedence and tab-local behavior. Keep existing reset fragment cleanup, delayed response, `NavigationSkipped` and reused-link regression tests.
- Run focused Playwright at 320/390/1440, Angular unit/lint/build and repository `npm run verify`; then two independent exact-head code/security reviews and hosted Verify before merge.
- No schema, endpoint, provider, credential, deploy, feature flag or activation change.

## Deferred decision

The current recovery contract has no server correlation between a request and its emailed reset link. A local flow-only marker would attach an unrelated reset to an old purchase intent. Reset-email continuation therefore has NO-GO and is excluded from this implementation and PR.

