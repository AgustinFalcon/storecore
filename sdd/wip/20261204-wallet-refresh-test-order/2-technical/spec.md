# Technical spec: deterministic browser boundary

The existing `CheckoutWalletStore` sets the closed `WalletReadState.Loading` before its HTTP read and ignores refresh while loading. The OnPush/AsyncPipe view may still display the previous `Unavailable` state while Playwright's request route already counted the next request. The test must therefore hold the malformed third response at its route boundary, observe `aria-busy=true` and disabled refresh, release the response, then observe `aria-busy=false`, enabled refresh and the fail-closed message before pressing Enter a fourth time. The final valid-zero response has distinct visible text, which proves completion.

Use an explicit one-shot promise gate in the test fixture only; no sleep, retry count, product code change, new wire string or test-only production hook. Preserve the existing closed `WalletReadState.fromWire` boundary. The gate must always be released by the normal test path.

Evidence: #579 postmerge Verify `47280789495` frontend failed 1/235 at `e2e/checkout-wallet.spec.ts:27` after 234 passes. This timing explanation is a source-supported hypothesis until the corrected test passes targeted and hosted runs; no production defect is asserted from that log alone.
