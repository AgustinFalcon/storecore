# Functional contract

At `/checkout`, the selected CUSTOMER sees server-reported available, held, recovery-pending and next-expiry points separately, before choosing points. No subtraction, invented balance or Number conversion of signed-Long magnitudes. Explicit refresh performs only a GET. A pending read clears old values; unavailable or invalid data is not a zero balance. The existing reservation/checkout commands retain their authority and fresh wallet validation; summary is informational and cannot enable a payment or change a quote.

Actor, authentication epoch or active context changes erase the summary and cancel outstanding reads; late responses cannot disclose another principal's wallet. No browser persistence. Mobile390/desktop1440 layouts wrap exact large values, accessible labelled region, status and keyboard-operable refresh with stable focus. Error permits retry. Current wire contract still rejects nonzero recovery-pending until its backend contract evolves; do not relax this rule for display.

Excluded: wallet history route, admin adjustments/reconciliation, settlement, provider activation, upload and demo balances. Existing read-only GET requires no backend change.
