# Gallery delivery using the existing catalog contract

Approved bounded slice: improve general product photography now without waiting for managed uploads. Product detail honors existing ProductMedia IDs, primary and sortOrder, lets buyers choose multiple photographs by keyboard/touch and recovers from broken photos without loops. Same-product rereads preserve a selected photo only while its identity and URL remain valid; another product resets selection to its cover. Missing/all-broken images show an accessible empty state and an explicit retry after failures.

Admin replaces the raw multiline URL field with labeled URL rows, previews, add/remove and reorder controls. This edits the same legacy images array and saves through the existing product command. Operator permissions and backend enforcement are unchanged for this legacy editor; this does NOT introduce managed-media ADMIN commands.

Blank/invalid rows show a field explanation and prevent product submission until corrected or removed, avoiding the backend legacy writer's silent omission of unsupported references. Preview accepts only HTTPS without embedded credentials and supported `/assets/` paths; it does not attempt arbitrary relative paths or insecure URLs. Existing valid local showcase images remain usable. Server validation remains authoritative.

Mobile acceptance at 390px: no horizontal viewport overflow, controls at least 44px high, thumbnails scroll within their region, readable count and image alt, visible focus. Desktop at 1440px: contained hero image, clear active thumbnail, keyboard-operable previous/next and selected-state announcements. No dead image controls when empty or all failed.

Not delivered: file upload, private staging, new media API, per-variant associations, crop, provider storage, managed alt text editing or publication. Those remain owned by `20261116-catalog-media-upload-and-variant-gallery`, TASK-005–011. Images never select a commerce variant or change cart intent, quantity or pricing.
