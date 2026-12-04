import { expect, test } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { wallet } from '../src/app/domain/loyalty/customer-loyalty.fixtures';

const envelope = (data: unknown) => ({ code: 200, data, message: null });

for (const width of [390, 1440]) {
  test(`synthetic wallet read/refresh is private and accessible at ${width}`, async ({ page }, testInfo) => {
    await page.setViewportSize({ width, height: 1000 });
    let fail = false;
    let malformed = false;
    let reads = 0;
    let writes = 0;
    let available = '9223372036854775807';
    let releaseMalformed!: () => void;
    const malformedResponse = new Promise<void>(resolve => { releaseMalformed = resolve; });

    await page.route('**/api/v1/**', async route => {
      const req = route.request();
      const path = new URL(req.url()).pathname;
      if (req.method() === 'POST') writes++;
      if (path.endsWith('/internal/me')) return route.fulfill({ status: 401, json: {} });
      if (path.endsWith('/customer/me')) return route.fulfill({ json: envelope({ id: '42', email: 'buyer@example.test', firstName: 'Buyer', lastName: 'Test', phone: '' }) });
      if (path.endsWith('/customer/auth/csrf')) return route.fulfill({ json: envelope({}), headers: { 'X-CSRF-Token': 'csrf' } });
      if (path.endsWith('/customer/loyalty')) {
        reads++;
        if (malformed) await malformedResponse;
        return fail
          ? route.fulfill({ status: 503, json: { secret: 'must not render' } })
          : route.fulfill({ json: envelope({
            ...wallet(), availablePoints: available, heldPoints: '9007199254740993',
            nextExpiryAt: available === '0' ? null : '2027-01-01T00:00:00Z',
            nextExpiryPoints: available === '0' ? '0' : '42',
            ...(malformed ? { policyVersion: 'future-private-policy' } : {}),
          }) });
      }
      if (path.endsWith('/customer/cart')) return route.fulfill({ json: envelope({ revision: 'a'.repeat(64), currency: 'ARS', deliveryOptions: [], lines: [] }) });
      if (path.endsWith('/customer/me/addresses')) return route.fulfill({ json: envelope([]) });
      return route.fulfill({ status: 404, json: {} });
    });

    await page.goto('/checkout');
    const summary = page.getByRole('region', { name: 'Tu saldo de puntos' });
    await expect(summary).toContainText(available);
    await expect(summary).toContainText('9007199254740993');
    await expect(summary).toContainText('42 puntos');
    await summary.screenshot({ path: testInfo.outputPath(`wallet-${width}.png`) });

    const refresh = summary.getByRole('button', { name: 'Actualizar saldo' });
    fail = true;
    await refresh.focus();
    await refresh.press('Enter');
    await expect(summary).toContainText('No pudimos consultar tu saldo');
    await expect(summary).not.toContainText(available);
    await expect(refresh).toBeFocused();

    fail = false;
    malformed = true;
    await refresh.press('Enter');
    await expect.poll(() => reads).toBe(3);
    await expect(summary).toHaveAttribute('aria-busy', 'true');
    await expect(refresh).toHaveAttribute('aria-disabled', 'true');
    releaseMalformed();
    await expect(summary).toHaveAttribute('aria-busy', 'false');
    await expect(refresh).toHaveAttribute('aria-disabled', 'false');
    await expect(summary).toContainText('No pudimos consultar tu saldo');
    await expect(summary).not.toContainText('future-private-policy');
    await expect(summary.locator('dl')).toHaveCount(0);

    malformed = false;
    available = '0';
    await refresh.press('Enter');
    await expect(summary).toContainText('No tenés puntos disponibles');
    await expect(summary).toContainText('Sin próximo vencimiento');
    expect(reads).toBe(4);
    expect(writes).toBe(0);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    const axe = await new AxeBuilder({ page }).include('[aria-label="Tu saldo de puntos"]').analyze();
    expect(axe.violations.filter(v => v.impact === 'serious' || v.impact === 'critical')).toEqual([]);
  });
}
