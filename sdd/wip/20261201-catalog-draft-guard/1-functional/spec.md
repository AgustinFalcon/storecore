# Productive catalog draft protection

Authorized bounded frontend slice: protect an unsaved product draft at `/user/catalog` when selecting New product, another SKU, navigating away or refreshing. Continue editing preserves all entered values; explicit discard permits only the requested action. A failed save retains the draft. Successful save establishes a clean draft. Loading blocks replacement. Logout, actor change or loss of permissions clears protected drafts and pending confirmations without restoring another actor's values.

The native accessible confirmation dialog names the consequence, initially focuses Continue editing, supports Escape and restores focus when cancelled. Browser refresh uses the browser's beforeunload confirmation; cancelling retains the mounted form, accepting discards it. No local/session storage or automatic post-refresh restoration is introduced.

Brand/category forms are independent and not part of product replacement. Their unsaved edits also prevent route/refresh loss. Independent option-editor publication keeps its existing contract. No backend, provider, activation, deployment or production completeness claim.
