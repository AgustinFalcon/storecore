# Functional spec: observable wallet refresh sequence

The buyer can refresh the informational points balance from checkout. A failed read leaves no previous balance visible and permits retry. A malformed response also fails closed without showing provider text. After another refresh returns a valid empty balance, the checkout shows zero points and no next expiry. Keyboard focus remains on the refresh button. No refresh changes points or places an order.

Acceptance: the browser test proves the 503, malformed and valid-empty outcomes in that order. It must observe each request's completed UI state before issuing the next keyboard action. A prior error message alone cannot prove completion of a later request.

Exclusions: no change to wallet domain parsing, payment, API wire contract, styling or backend behavior.
