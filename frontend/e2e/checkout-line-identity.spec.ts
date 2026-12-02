import AxeBuilder from '@axe-core/playwright';
import { expect, test } from '@playwright/test';
import { CartCurrency } from '../src/app/domain/cart/cart-currency';
import { DeliveryMode } from '../src/app/domain/cart/delivery';

const envelope = (data: unknown) => ({ code: 200, data, message: null });
const skus = ['DRILL-18V-KIT-EXTRA-LONG-RED', 'DRILL-18V-KIT-EXTRA-LONG-BLU'];
const amounts = [123456789.67, 987654321.12];

for (const [width, enlarged] of [[320, false], [390, false], [1024, false], [1440, false], [768, true]] as const) {
  test(`checkout identifies equal-name variants at ${width}px${enlarged ? ' with 200% text' : ''}`, async ({ page }) => {
    await page.setViewportSize({ width, height: 1000 });
    const writes: string[] = [];
    await page.route('**/api/v1/**', route => {
      const request = route.request(); const path = new URL(request.url()).pathname;
      if (!['GET', 'HEAD'].includes(request.method())) writes.push(`${request.method()} ${path}`);
      if (path.endsWith('/internal/me')) return route.fulfill({ status: 401, json: {} });
      if (path.endsWith('/customer/me')) return route.fulfill({ json: envelope({ id: '42', email: 'buyer@example.test', firstName: 'Buyer', lastName: 'Test', phone: '' }) });
      if (path.endsWith('/customer/auth/csrf')) return route.fulfill({ json: envelope({}), headers: { 'X-CSRF-Token': 'csrf' } });
      if (path.endsWith('/customer/cart')) return route.fulfill({ json: envelope({ revision: 'a'.repeat(64), currency: CartCurrency.Ars.wire,
        deliveryOptions: [{ mode: DeliveryMode.Pickup.wire, label: 'Retiro en local', cost: 0, currency: CartCurrency.Ars.wire,
          minDays: 0, maxDays: 1, requiresAddress: false, configurationVersion: 7, destination: 'Local', instructions: null }],
        lines: skus.map((sku, index) => ({ sku, name: 'Taladro 18 V', quantity: 1, originalUnitPrice: amounts[index],
          effectiveUnitPrice: amounts[index], discountAmount: 0, offerRef: null, campaignRef: null })) }) });
      if (path.endsWith('/customer/me/addresses')) return route.fulfill({ json: envelope([]) });
      return route.fulfill({ status: 404, json: {} });
    });
    await page.goto('/checkout');
    if (enlarged) await page.evaluate(() => { document.documentElement.style.fontSize = '200%'; });
    const items = page.locator('.sc-summary__lines li');
    await expect(items).toHaveCount(2);
    for (const [index, sku] of skus.entries()) {
      const item = items.nth(index);
      await expect(item).toContainText('Taladro 18 V × 1');
      await expect(item.locator('small')).toHaveText(`SKU ${sku}`);
      const amount = item.locator('strong.sc-summary__amount');
      await expect(amount).toContainText(index === 0 ? '123.456.789,67' : '987.654.321,12');
      const geometry = await item.evaluate(node => {
        const bounds = node.getBoundingClientRect();
        const sku = node.querySelector('small')!.getBoundingClientRect();
        const price = node.querySelector('strong')!.getBoundingClientRect();
        return { itemRight: bounds.right, skuRight: sku.right, skuWidth: sku.width, priceRight: price.right, priceTop: price.top, skuBottom: sku.bottom };
      });
      expect(geometry.skuWidth).toBeGreaterThan(100);
      expect(geometry.skuRight).toBeLessThanOrEqual(geometry.itemRight + 1);
      expect(geometry.priceRight).toBeLessThanOrEqual(geometry.itemRight + 1);
      expect(geometry.priceTop).toBeGreaterThanOrEqual(geometry.skuBottom - 1);
    }
    const overflow = await page.evaluate(() => [...document.querySelectorAll('body *')]
      .filter(node => node.getBoundingClientRect().right > innerWidth + 1)
      .slice(0, 12)
      .map(node => `${node.tagName.toLowerCase()}.${String(node.className).trim().replaceAll(' ', '.')}`));
    expect(overflow).toEqual([]);
    expect(writes).toEqual([]);
    const axe = await new AxeBuilder({ page }).analyze();
    expect(axe.violations.filter(item => item.impact === 'serious' || item.impact === 'critical')).toEqual([]);
  });
}
