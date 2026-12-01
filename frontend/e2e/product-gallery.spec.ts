import AxeBuilder from '@axe-core/playwright';
import { expect, test } from '@playwright/test';
import { RouteActor } from '../src/app/features/navigation/productive-route-manifest';
import { installProductiveRouteFixture } from './support/productive-route-fixture';

const front = '/assets/gallery-front.svg';
const back = '/assets/gallery-back.svg';
const envelope = (data: unknown) => ({ code: 200, data, message: null, errorCode: null, retryable: null, traceId: null });
function product(images: string[]) {
  return { id: 'gallery-product', sku: 'ROUTE-SKU-1', name: 'Taladro con fotografías', description: 'Producto de prueba', brand: 'Marca', category: 'Herramientas', status: 'ACTIVE', productBasePrice: 100,
    images, media: images.map((url, index) => ({ id: `photo-${index}`, url, sortOrder: index, primary: index === images.length - 1 })),
    price: { base: 100, original: 100, effective: 100 }, variants: [{ id: 'gallery-variant', sku: 'ROUTE-SKU-1', name: 'Principal', status: 'ACTIVE', availability: 'AVAILABLE', attributes: {}, pricePolicy: { mode: 'INHERITED', base: null },
      price: { state: 'KNOWN', price: { base: 100, original: 100, effective: 100 } }, inventory: { sku: 'ROUTE-SKU-1', state: 'KNOWN', available: 4, reserved: 0, safety: 0, onHand: 4, saleable: 4 } }] };
}
for (const width of [390, 1440]) {
  test(`gallery and legacy editor work at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 1000 });
    await installProductiveRouteFixture(page, RouteActor.Admin);
    let broken = false;
    await page.route('**/assets/gallery-*.svg', route => broken ? route.fulfill({ status: 404, body: '' }) : route.fulfill({ contentType: 'image/svg+xml', body: `<svg xmlns="http://www.w3.org/2000/svg" width="640" height="640"><rect width="640" height="640" fill="${route.request().url().includes('front') ? '#cbd5e1' : '#94a3b8'}"/><rect x="100" y="200" width="440" height="160" rx="30" fill="#1e3a5f"/></svg>` }));
    await page.route('**/api/v1/catalog/products/ROUTE-SKU-1', route => route.fulfill({ json: envelope(product([back, front])) }));
    await page.goto('/catalog/ROUTE-SKU-1');
    const gallery = page.locator('sc-product-gallery');
    await expect(gallery.locator('figure img')).toHaveAttribute('src', front);
    await gallery.getByRole('button', { name: 'Foto anterior' }).click();
    await expect(gallery.locator('figure img')).toHaveAttribute('src', back);
    await gallery.getByRole('button', { name: 'Ver foto 2 de Taladro con fotografías', exact: true }).focus();
    await page.keyboard.press('Enter');
    await expect(gallery.locator('figure img')).toHaveAttribute('src', front);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
    const axe = await new AxeBuilder({ page }).analyze();
    expect(axe.violations.filter(item => item.impact === 'serious' || item.impact === 'critical')).toEqual([]);
    broken = true; await page.reload();
    await expect(gallery.getByRole('button', { name: 'Reintentar fotografías' })).toBeVisible();
    await expect(gallery.getByRole('button', { name: 'Foto siguiente' })).toHaveCount(0);
    broken = false; await gallery.getByRole('button', { name: 'Reintentar fotografías' }).click();
    await expect(gallery.locator('figure img')).toHaveAttribute('src', front);

    let saved: string[] | null = null;
    await page.route('**/api/v1/user/catalog?*', route => route.fulfill({ json: envelope({ items: [product([front, back])], total: 1, page: 0, size: 50, truncated: false }) }));
    await page.route('**/api/v1/user/catalog/products/ROUTE-SKU-1', route => {
      saved = route.request().postDataJSON().images;
      return route.fulfill({ json: envelope(product(saved ?? [])) });
    });
    await page.goto('/user/catalog');
    await page.getByRole('button', { name: 'ROUTE-SKU-1', exact: true }).click();
    const editor = page.locator('sc-legacy-photo-editor');
    await expect(editor.getByLabel('Foto 1 · portada')).toHaveValue(front);
    await editor.getByRole('button', { name: 'Mover foto 2 antes', exact: true }).click();
    await expect(editor.getByLabel('Foto 1 · portada')).toHaveValue(back);
    await expect(editor.getByLabel('Foto 1 · portada')).toBeFocused();
    await editor.getByText('Vista previa de la galería', { exact: true }).click();
    await expect(editor.locator('figure img')).toHaveAttribute('src', back);
    await editor.getByRole('button', { name: 'Quitar foto 2', exact: true }).click();
    await editor.getByRole('button', { name: 'Agregar foto por enlace' }).click();
    for (const invalid of ['http://invalid.test/photo.jpg', 'https://images.test/photo[1].jpg', 'https://images.test/a%zz.jpg', 'https://imágenes.test/photo.jpg']) {
      await editor.getByLabel('Foto 2', { exact: true }).fill(invalid);
      await page.getByRole('button', { name: 'Guardar producto', exact: true }).click();
      await expect(page.getByRole('alert')).toContainText('enlaces de fotos inválidos');
      await expect(editor.getByLabel('Foto 2', { exact: true })).toHaveValue(invalid);
      expect(saved).toBeNull();
    }
    await editor.getByRole('button', { name: 'Quitar foto 2', exact: true }).click();
    await page.getByRole('button', { name: 'Guardar producto', exact: true }).click();
    await expect.poll(() => saved).toEqual([back]);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
    expect(await page.locator('input[type="file"]').count()).toBe(0);
  });
}
