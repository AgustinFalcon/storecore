import AxeBuilder from '@axe-core/playwright';
import { expect, test } from '@playwright/test';
import { UserRole } from '../src/app/domain/user/user-role';

const envelope = (data: unknown) => ({ code: 200, data, message: null });
const amount = 12_345_678.99;

for (const width of [390, 1024, 1440]) {
  test(`operator dashboard keeps large ARS cents inside its cards at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    const writes: string[] = [];
    await page.route('**/api/v1/**', route => {
      const request = route.request(); const path = new URL(request.url()).pathname;
      if (!['GET', 'HEAD'].includes(request.method())) writes.push(`${request.method()} ${path}`);
      if (path.endsWith('/internal/me')) return route.fulfill({ json: envelope({ id: '7', roles: [UserRole.Operator.wire] }) });
      if (path.endsWith('/customer/me')) return route.fulfill({ status: 401, json: {} });
      if (path.endsWith('/internal/auth/csrf')) return route.fulfill({ json: envelope({}), headers: { 'X-CSRF-Token': 'csrf' } });
      if (path.endsWith('/user/overview')) return route.fulfill({ json: envelope({
        period: 'TODAY', timezone: 'America/Argentina/Buenos_Aires', fromInclusive: '2026-11-14T03:00:00Z', toExclusive: '2026-11-15T03:00:00Z',
        accreditedRevenue: { state: 'KNOWN', value: amount, reason: null }, orderCount: { state: 'KNOWN', value: 2, reason: null },
        activeCustomerCount: { state: 'KNOWN', value: 2, reason: null }, inventoryAtRiskCount: { state: 'KNOWN', value: 0, reason: null },
        pendingPayments: { state: 'KNOWN', reason: null, totalCount: 1, truncated: false, items: [{ orderId: 17, orderNumber: 'SC-17', total: amount, createdAt: '2026-11-14T10:00:00Z', reason: 'PENDING' }] },
        fulfillment: { state: 'KNOWN', reason: null, totalCount: 1, truncated: false, items: [{ orderId: 29, orderNumber: 'SC-29', total: amount, paidAt: '2026-11-14T11:00:00Z', shipmentState: 'PREPARING' }] },
        lowStock: { state: 'KNOWN', reason: null, totalCount: 0, truncated: false, items: [] },
      }) });
      return route.fulfill({ status: 404, json: {} });
    });
    await page.goto('/user/home');
    await expect(page.getByRole('heading', { name: 'Resumen operativo' })).toBeVisible();
    for (const selector of ['.sc-metric:first-child strong', 'section[aria-labelledby="pending-title"] li strong', 'section[aria-labelledby="fulfillment-title"] li strong']) {
      const money = page.locator(selector);
      await expect(money).toContainText('12.345.678,99');
      const geometry = await money.evaluate(node => {
        const ownerElement = node.closest('article,li')!;
        const owner = ownerElement.getBoundingClientRect();
        const peer = ownerElement.querySelector(':scope > span, :scope > div')!.getBoundingClientRect();
        const range = document.createRange(); range.selectNodeContents(node);
        const glyphs = [...range.getClientRects()].map(rect => ({ left: rect.left, right: rect.right, top: rect.top, bottom: rect.bottom }));
        return { owner: { left: owner.left, right: owner.right, top: owner.top, bottom: owner.bottom },
          peer: { left: peer.left, right: peer.right, top: peer.top, bottom: peer.bottom }, glyphs };
      });
      expect(geometry.glyphs.length).toBeGreaterThan(0);
      for (const glyph of geometry.glyphs) {
        expect(glyph.left).toBeGreaterThanOrEqual(geometry.owner.left - 1);
        expect(glyph.right).toBeLessThanOrEqual(geometry.owner.right + 1);
        expect(glyph.top).toBeGreaterThanOrEqual(geometry.owner.top - 1);
        expect(glyph.bottom).toBeLessThanOrEqual(geometry.owner.bottom + 1);
        const overlapsPeer = glyph.left < geometry.peer.right && glyph.right > geometry.peer.left
          && glyph.top < geometry.peer.bottom && glyph.bottom > geometry.peer.top;
        expect(overlapsPeer).toBe(false);
      }
    }
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    expect(writes).toEqual([]);
    const axe = await new AxeBuilder({ page }).analyze();
    expect(axe.violations.filter(item => item.impact === 'serious' || item.impact === 'critical')).toEqual([]);
  });
}
