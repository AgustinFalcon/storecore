# Functional specification — checkout line identity

The current checkout summary shows product name × quantity and line amount. Two cart lines can have the same name but distinct variant SKUs. The buyer must be able to verify which variant is included before starting payment.

## Acceptance

1. Each checkout summary line visibly presents name, quantity, exact SKU and current line amount together. Identically named lines with distinct SKUs remain distinguishable in visual and accessible reading order.
2. The summary continues to reflect the authoritative `summaryLines`: current cart before an admitted attempt, immutable attempt lines during payment retry. A retry with attempt SKU `OLD` and refreshed cart SKU `NEW` must show only `OLD`, with its own quantity and amount, and must not read or write to resolve the display.
3. A missing/invalid line identity follows the existing closed cart boundary and cannot produce a fabricated SKU or payable amount.
4. At 320/390/1440 px and 200% text enlargement at a 768 px viewport, two same-name SKUs differing only in their final characters and a long formatted amount remain fully visible and readable. The amount may occupy its own row within the same list item when side-by-side space is insufficient. The SKU never collapses to a one-character-wide column; no page-level horizontal overflow occurs, including in the shared header.
5. Payment, delivery, loyalty, stock and cart mutations are unchanged. Rendering the SKU must not trigger a read or write.
