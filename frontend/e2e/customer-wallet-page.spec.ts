import { expect, Page, Route, test } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { wallet } from '../src/app/domain/loyalty/customer-loyalty.fixtures';
import { CustomerWalletAuthority, CustomerWalletPhase } from '../src/app/domain/loyalty/customer-wallet-state';
import { RouteActor } from '../src/app/features/navigation/productive-route-manifest';
import { installProductiveRouteFixture } from './support/productive-route-fixture';
const envelope = (data: unknown) => ({ code: 200, data, message: null });
function barrier() {
  let resolve!: (route: Route) => void;
  const received = new Promise<Route>(done => { resolve = done; });
  return { received, hold: (route: Route) => resolve(route) };
}
async function epoch(page: Page): Promise<void> {
  await page.evaluate(() => {
    const ng = (window as unknown as { ng: { getComponent(element: Element | null): { customer: { beginAuthenticationEpoch(): void } } } }).ng;
    ng.getComponent(document.querySelector('sc-shell')).customer.beginAuthenticationEpoch();
  });
}
test.use({ trace: 'on' });
for (const width of [390, 1440]) test(`controlled HTTP wallet states, precision, focus and a11y ${width}`, async ({ page }, info) => {
  await page.setViewportSize({ width, height: 1000 });
  await installProductiveRouteFixture(page, RouteActor.Customer);
  let payload = { ...wallet(), availablePoints: '9223372036854775807', heldPoints: '9007199254740993', nextExpiryAt: '2027-01-01T00:00:00Z' as string | null, nextExpiryPoints: '42' };
  let status = 200, reads = 0, mutations = 0;
  const initial = barrier();
  await page.route('**/api/v1/customer/loyalty**', route => {
    if (route.request().method() !== 'GET') mutations++;
    if (++reads === 1) return initial.hold(route);
    return route.fulfill({ status, json: status === 200 ? envelope(payload) : { private: 'PRIVATE-ERROR' } });
  });
  await page.goto('/customer/loyalty');
  const view = page.locator('sc-customer-wallet-view'), refresh = view.getByRole('button', { name: 'Actualizar saldo' });
  const pending = await initial.received;
  await expect(view.getByRole('status')).toHaveText(CustomerWalletPhase.Loading.label);
  await expect(refresh).toHaveAttribute('aria-disabled', 'true');
  await pending.fulfill({ json: envelope(payload) });
  await expect(view).toContainText(payload.availablePoints); await expect(view).toContainText(payload.heldPoints);
  await expect(view.locator('.points').nth(2)).toHaveText('42'); await expect(view.locator('time')).toContainText('01/01/2027 00:00 UTC');
  await expect(page.getByRole('link', { name: 'Puntos', exact: true })).toBeVisible();
  const amounts = await view.locator('.points').evaluateAll(elements => elements.map(element => {
    const owner = element.getBoundingClientRect();
    const range = document.createRange(); range.selectNodeContents(element);
    const glyphs = [...range.getClientRects()].filter(rect => rect.width > 0 && rect.height > 0);
    return { ownerLeft: owner.left, ownerRight: owner.right,
      lines: new Set(glyphs.map(rect => Math.round(rect.top))).size,
      glyphs: glyphs.map(rect => ({ left: rect.left, right: rect.right })) };
  }));
  expect(amounts.every(amount => amount.lines === 1 && amount.glyphs.length > 0
    && amount.glyphs.every(rect => rect.left >= amount.ownerLeft - 1 && rect.right <= amount.ownerRight + 1)),
    JSON.stringify(amounts)).toBe(true);
  await view.screenshot({ path: info.outputPath(`wallet-${width}.png`) });
  status = 503; await refresh.focus(); await refresh.press('Enter');
  await expect(view.getByRole('status')).toHaveText(CustomerWalletPhase.Unavailable.label);
  await expect(view.locator('dl')).toHaveCount(0); await expect(refresh).toBeFocused();
  status = 403; await refresh.press('Enter'); await expect(view.getByRole('status')).toHaveText(CustomerWalletPhase.Denied.label);
  await expect(view).not.toContainText(CustomerWalletPhase.Empty.label);
  status = 200; payload = { ...payload, recoveryPendingPoints: '1' }; await refresh.press('Enter');
  await expect(view.getByRole('status')).toHaveText(CustomerWalletPhase.Unknown.label); await expect(view.locator('dl')).toHaveCount(0);
  payload = { ...wallet(), availablePoints: '0', heldPoints: '0', nextExpiryAt: null, nextExpiryPoints: '0' }; await refresh.press('Enter');
  await expect(view.getByRole('status')).toHaveText(CustomerWalletPhase.Empty.label); await expect(view).toContainText('Sin próximo vencimiento');
  expect(reads).toBe(5); expect(mutations).toBe(0); await expect(view).not.toContainText('PRIVATE-ERROR');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  const axe = await new AxeBuilder({ page }).include('sc-customer-wallet-view').analyze();
  expect(axe.violations.filter(item => item.impact === 'serious' || item.impact === 'critical')).toEqual([]);
  expect(await page.evaluate(() => Object.keys(localStorage).filter(key => /wallet|loyalty/i.test(key)))).toEqual([]);
});
test('controlled logout revokes mounted wallet before POST completes and late GET cannot revive A', async ({ page }, info) => {
  await installProductiveRouteFixture(page, RouteActor.Customer);
  const logout = barrier(), delayed = barrier(); let reads = 0, signedOutProbes = 0;
  let signedIn = true;
  await page.route('**/api/v1/customer/me', route => {
    if (signedIn) return route.fulfill({ json: envelope({ id: 'route-customer-1', email: 'route.customer@example.test', firstName: 'Cliente', lastName: 'Ruta', phone: '' }) });
    signedOutProbes++;
    return route.fulfill({ status: 401, json: { code: 401 } });
  });
  await page.route('**/api/v1/customer/auth/logout', logout.hold);
  await page.route('**/api/v1/customer/loyalty', route => ++reads === 2 ? delayed.hold(route) : route.fulfill({ json: envelope({ ...wallet(), availablePoints: '713' }) }));
  await page.goto('/customer/loyalty'); const view = page.locator('sc-customer-wallet-view');
  await expect(view).toContainText('713');
  await epoch(page); await expect(view.locator('dl')).toHaveCount(0);
  await view.getByRole('button', { name: 'Actualizar saldo' }).click(); const late = await delayed.received;
  await page.getByRole('button', { name: 'Cerrar sesión' }).click(); const revoke = await logout.received;
  await expect(view.getByRole('status')).toHaveText(CustomerWalletAuthority.Unknown.label);
  await expect(view.locator('dl')).toHaveCount(0); await expect(view).not.toContainText(CustomerWalletPhase.Empty.label);
  await late.fulfill({ json: envelope({ ...wallet(), availablePoints: '999713' }) }).catch(() => undefined);
  await expect(view).not.toContainText('999713'); await view.getByRole('button', { name: 'Actualizar saldo' }).press('Enter'); expect(reads).toBe(2);
  await info.attach('controlled-transport', { body: 'Synthetic HTTP. A visible -> epoch clears -> GET held -> logout POST held -> denied mounted DOM -> late GET ignored/cancelled -> zero new reads.', contentType: 'text/plain' });
  signedIn = false;
  await revoke.fulfill({ json: envelope(null) });
  await expect(page.getByRole('heading', { name: 'Ingresar', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Cerrar sesión' })).toHaveCount(0);
  await expect(page.locator('sc-customer-wallet-view')).toHaveCount(0);
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Ingresar', exact: true })).toBeVisible();
  await page.goto('/customer/loyalty');
  await expect(page).toHaveURL(/\/login\?returnTo=CUSTOMER_LOYALTY/);
  await expect(page.getByRole('heading', { name: 'Ingresar', exact: true })).toBeVisible();
  await expect(page.locator('sc-customer-wallet-view')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Cerrar sesión' })).toHaveCount(0);
  await expect(page.locator('body')).not.toContainText('713');
  expect(reads).toBe(2); expect(signedOutProbes).toBeGreaterThan(0);
  await info.attach('durable-signed-out', { body: JSON.stringify({ signedOutProbes, walletReads: reads, reloadedLogin: true, protectedNavigationDenied: true }), contentType: 'application/json' });
});
for (const actor of [RouteActor.Anonymous, RouteActor.Operator]) test(`guard prevents wallet transport for ${actor.wire}`, async ({ page }) => {
  await installProductiveRouteFixture(page, actor); let reads = 0;
  await page.route('**/api/v1/customer/loyalty', route => { reads++; return route.fulfill({ json: envelope(wallet()) }); });
  await page.goto('/customer/loyalty'); await expect(page).toHaveURL(/\/login\?returnTo=CUSTOMER_LOYALTY/);
  expect(reads).toBe(0); await expect(page.locator('sc-customer-wallet-view')).toHaveCount(0);
});

test('real interceptor turns controlled wallet 401 into actionable sign-in without stale balance', async ({ page }) => {
  await installProductiveRouteFixture(page, RouteActor.Customer); let reads = 0;
  await page.route('**/api/v1/customer/loyalty', route => ++reads === 1 ? route.fulfill({ json: envelope({ ...wallet(), availablePoints: '999713' }) }) : route.fulfill({ status: 401, json: { message: 'PRIVATE-401' } }));
  await page.goto('/customer/loyalty'); const view = page.locator('sc-customer-wallet-view'); await expect(view).toContainText('999713');
  await view.getByRole('button', { name: 'Actualizar saldo' }).click();
  await expect(view.getByRole('status')).toHaveText(CustomerWalletAuthority.SignIn.label);
  await expect(view.locator('dl')).toHaveCount(0); await expect(view).not.toContainText('999713'); await expect(view).not.toContainText('PRIVATE-401');
  await expect(view.getByRole('link', { name: 'Iniciar sesión' })).toHaveAttribute('href', '/login?returnTo=CUSTOMER_LOYALTY');
  await view.getByRole('button', { name: 'Actualizar saldo' }).press('Enter'); expect(reads).toBe(2);
});
