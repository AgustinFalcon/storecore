import AxeBuilder from '@axe-core/playwright';
import { expect, test } from '@playwright/test';
import { RouteActor } from '../src/app/features/navigation/productive-route-manifest';
import { installProductiveRouteFixture } from './support/productive-route-fixture';

for (const width of [390, 1440]) {
  test(`catalog preserves edits and confirms replacement and navigation at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 1000 });
    await installProductiveRouteFixture(page, RouteActor.Admin);
    await page.goto('/user/catalog');
    await expect(page.getByRole('button', { name: 'ROUTE-SKU-1', exact: true })).toBeVisible();
    const name = page.locator('input[name="name"]');
    await name.fill('Mi producto sin guardar');
    await page.getByRole('button', { name: 'Nuevo producto', exact: true }).click();
    const dialog = page.getByRole('dialog', { name: 'Tenés cambios sin guardar' });
    await expect(dialog).toBeVisible();
    await expect(dialog.getByRole('button', { name: 'Continuar editando' })).toBeFocused();
    const axe = await new AxeBuilder({ page }).analyze();
    expect(axe.violations.filter(item => item.impact === 'critical' || item.impact === 'serious')).toEqual([]);
    await page.keyboard.press('Escape');
    await expect(name).toHaveValue('Mi producto sin guardar');
    await expect(page.getByRole('button', { name: 'Nuevo producto', exact: true })).toBeFocused();
    await page.getByRole('button', { name: 'ROUTE-SKU-1', exact: true }).click();
    await dialog.getByRole('button', { name: 'Descartar cambios' }).click();
    await expect(name).toHaveValue('Taladro de ruta');
    await name.fill('Edición que falla');
    await page.route('**/api/v1/user/catalog/products/**', route => route.fulfill({ status: 500, json: { code: 500, message: 'Guardado rechazado', data: null } }));
    await page.getByRole('button', { name: 'Guardar producto', exact: true }).click();
    await expect(page.getByRole('alert')).toContainText('Guardado rechazado');
    await expect(name).toHaveValue('Edición que falla');
    const refreshWarning = page.waitForEvent('dialog');
    await page.evaluate(() => { setTimeout(() => window.location.reload(), 0); });
    const warning = await refreshWarning;
    expect(warning.type()).toBe('beforeunload');
    await warning.dismiss();
    await expect(name).toHaveValue('Edición que falla');
    await page.locator('a[href="/user/home"]').first().click();
    await expect(dialog).toBeVisible();
    await dialog.getByRole('button', { name: 'Continuar editando' }).click();
    await expect(page).toHaveURL(/\/user\/catalog$/);
    await page.locator('a[href="/user/home"]').first().click();
    await dialog.getByRole('button', { name: 'Descartar cambios' }).click();
    await expect(page).toHaveURL(/\/user\/home$/);
  });
}
