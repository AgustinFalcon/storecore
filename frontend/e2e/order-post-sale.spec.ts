import { expect, Page, test } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { OrderStatus } from '../src/app/domain/order/commerce-states';
import { OrderFactState } from '../src/app/domain/order/order-projection';
import { ReturnEligibility } from '../src/app/domain/order/return-eligibility';

const envelope = (data: unknown) => ({ code: 200, data, message: null, errorCode: null, retryable: null, traceId: null });
const unavailable = { state: 'UNAVAILABLE', value: null, reason: 'SOURCE_MISSING' };
const detail = {
  id: '101', orderNumber: 'ORD-101', createdAt: '2026-11-08T10:00:00Z', updatedAt: '2026-11-08T11:00:00Z',
  orderStatus: 'PAID', paymentStatus: 'APPROVED', shipmentStatus: 'DELIVERED', tracking: null,
  rmaStatus: 'NONE', fulfillmentEligibility: 'ELIGIBLE', shipmentAction: null, rmaAction: 'RECEIVED',
  currency: 'ARS', subtotal: 90, shippingCost: 10, total: 100,
  deliveryDecision: { state: 'LEGACY_MISSING_BLOCK', value: null },
  lines: [{ sku: 'SKU-101', name: 'Producto histórico', quantity: 1, originalUnitPrice: 90, effectiveUnitPrice: 90, discountAmount: 0 }],
  buyerName: unavailable, buyerEmail: unavailable, payment: { state: 'KNOWN', value: 'APPROVED', reason: null },
  delivery: { state: 'KNOWN', value: { recipient: null, street: 'Calle 123', city: 'Ciudad', province: 'Provincia', postalCode: '1234', country: null }, reason: null },
  timeline: { state: 'KNOWN', value: [{ id: 'event-1', kind: 'ORDER_CREATED', occurredAt: '2026-11-08T10:00:00Z', actor: 'INTERNAL-SECRET', payload: 'RAW-SECRET' }], reason: null },
  returnEligibility: 'ELIGIBLE',
};

async function mockSession(page: Page, realm: 'customer' | 'user', reads: URL[], methods: string[]): Promise<void> {
  await page.route('**/api/v1/**', async (route) => {
    const url = new URL(route.request().url());
    const path = url.pathname;
    if (path.endsWith('/customer/me') && realm === 'customer') return route.fulfill({ json: envelope({ id: '1', email: 'current@example.com', firstName: 'Actual', lastName: 'Cuenta' }) });
    if (path.endsWith('/internal/me') && realm === 'user') return route.fulfill({ json: envelope({ id: 'operator-1', roles: ['OPERATOR'] }) });
    if (path.endsWith('/auth/csrf')) return route.fulfill({ json: envelope({}), headers: { 'X-CSRF-Token': 'csrf' } });
    if (path.endsWith('/catalog/categories')) return route.fulfill({ json: envelope([]) });
    if (path.endsWith('/health')) return route.fulfill({ json: envelope({ status: 'UP' }) });
    if (path.includes('/orders')) {
      reads.push(url); methods.push(route.request().method());
      if (!path.includes('/' + realm + '/orders')) return route.fulfill({ status: 403, json: {} });
      if (path.endsWith('/101')) return route.fulfill({ json: envelope(detail) });
      const second = url.searchParams.get('page') === '1';
      const item = second ? { ...detail, id: '102', orderNumber: 'ORD-102', orderStatus: 'UNKNOWN', paymentStatus: 'UNKNOWN', payment: { state: 'UNAVAILABLE', value: null, reason: 'SOURCE_CONTRADICTORY' } } : detail;
      return route.fulfill({ json: envelope({ items: [item], page: second ? 1 : 0, size: 25, total: 26, truncated: !second }) });
    }
    return route.fulfill({ status: path.endsWith('/me') ? 401 : 503, json: {} });
  });
}

for (const width of [320, 390, 768, 1440]) {
  test(`customer order paging, safe post-sale facts and accessibility at ${width}`, async ({ page }) => {
    await page.setViewportSize({ width, height: 1000 });
    const reads: URL[] = []; const methods: string[] = [];
    await mockSession(page, 'customer', reads, methods);
    await page.goto('/customer/orders');
    await expect(page.getByRole('heading', { name: 'Mis pedidos', exact: true })).toBeVisible();
    const orderLink = page.getByRole('link', { name: `Pedido ${detail.orderNumber}`, exact: true });
    await expect(orderLink).toBeVisible();
    await expect(orderLink).toHaveAttribute('href', '/customer/orders/101');
    await expect(page.getByRole('link', { name: detail.id, exact: true })).toHaveCount(0);
    await page.getByRole('button', { name: 'Siguiente', exact: true }).click();
    await expect(page.getByRole('link', { name: 'Pedido ORD-102', exact: true })).toBeVisible();
    expect(reads.at(-1)?.searchParams.get('page')).toBe('1');
    await expect(page.getByText('pago ' + OrderFactState.Unavailable.label, { exact: true })).toBeVisible();
    await page.getByRole('combobox', { name: 'Estado de orden', exact: true }).selectOption({ label: OrderStatus.Paid.label });
    await expect(orderLink).toBeVisible();
    expect(reads.at(-1)?.searchParams.get('orderStatus')).toBe(OrderStatus.Paid.wire);
    expect(reads.at(-1)?.searchParams.get('page')).toBe('0');
    await orderLink.focus();
    await expect(orderLink).toBeFocused();
    await orderLink.press('Enter');
    await expect(page).toHaveURL(/\/customer\/orders\/101$/);
    await expect(page.getByRole('heading', { name: 'Pedido ORD-101', exact: true })).toBeVisible();
    await expect(page.getByText(ReturnEligibility.Eligible.label, { exact: true })).toBeVisible();
    await expect(page.getByText('Calle 123', { exact: true })).toBeVisible();
    await expect(page.locator('body')).not.toContainText('INTERNAL-SECRET');
    await expect(page.locator('body')).not.toContainText('RAW-SECRET');
    await expect(page.locator('body')).not.toContainText('current@example.com');
    await expect(page.getByRole('button', { name: /devolución|RMA|recibido/i })).toHaveCount(0);
    expect(reads.every((url) => url.pathname.includes('/customer/orders'))).toBe(true);
    expect(methods.every((method) => method === 'GET')).toBe(true);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
    const results = await new AxeBuilder({ page }).analyze();
    expect(results.violations.filter((item) => item.impact === 'serious' || item.impact === 'critical')).toEqual([]);
    await page.getByRole('link', { name: 'Volver a mis pedidos', exact: true }).click();
    await expect(page).toHaveURL(/\/customer\/orders$/);
    await expect(orderLink).toBeVisible();
  });
}

test('missing public number preserves a generic buyer identity through list, detail and back', async ({ page }) => {
  const reads: URL[] = []; const methods: string[] = [];
  await mockSession(page, 'customer', reads, methods);
  const order = { ...detail, id: 'technical-secret-87', orderNumber: null };
  await page.route('**/api/v1/customer/orders**', route => {
    reads.push(new URL(route.request().url())); methods.push(route.request().method());
    return route.fulfill({ json: envelope(route.request().url().endsWith('/technical-secret-87') ? order :
      { items: [order], page: 0, size: 25, total: 1, truncated: false }) });
  });
  await page.goto('/customer/orders');
  const link = page.getByRole('link', { name: 'Ver detalle del pedido', exact: true });
  await expect(link).toHaveAttribute('href', '/customer/orders/technical-secret-87');
  await expect(page.locator('body')).not.toContainText(order.id);
  await link.focus();
  await link.press('Enter');
  await expect(page.getByRole('heading', { name: 'Detalle del pedido', exact: true })).toBeVisible();
  await expect(page.locator('body')).not.toContainText(order.id);
  await page.getByRole('link', { name: 'Volver a mis pedidos', exact: true }).click();
  await expect(link).toBeVisible();
  expect(methods.every(method => method === 'GET')).toBe(true);
});

for (const width of [320, 390, 768, 1440]) {
  test(`long public order identity and historical facts remain readable at ${width}`, async ({ page }) => {
    await page.setViewportSize({ width, height: 1000 });
    const reads: URL[] = []; const methods: string[] = [];
    await mockSession(page, 'customer', reads, methods);
    const order = { ...detail, orderNumber: 'SC-' + '481'.repeat(25),
      createdAt: '2026-11-08T02:30:00Z', updatedAt: '2026-11-08T03:30:00+01:00',
      lines: [{ ...detail.lines[0], name: 'Descripción histórica extensa del producto comprado '.repeat(5) + 'MODEL'.repeat(50) }] };
    await page.route('**/api/v1/customer/orders**', route => {
      methods.push(route.request().method());
      return route.fulfill({ json: envelope(route.request().url().endsWith('/101') ? order :
        { items: [order], page: 0, size: 25, total: 1, truncated: false }) });
    });
    await page.goto('/customer/orders');
    const link = page.getByRole('link', { name: `Pedido ${order.orderNumber}`, exact: true });
    await expect(link).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    const listAxe = await new AxeBuilder({ page }).analyze();
    expect(listAxe.violations.filter(item => item.impact === 'serious' || item.impact === 'critical')).toEqual([]);
    for (let tab = 0; tab < 30 && !(await link.evaluate(node => node === document.activeElement)); tab++) {
      await page.keyboard.press('Tab');
    }
    await expect(link).toBeFocused();
    await link.press('Enter');
    await expect(page.getByRole('heading', { name: `Pedido ${order.orderNumber}`, exact: true })).toBeVisible();
    await expect(page.getByText(/Hora de Argentina/).first()).toBeVisible();
    await page.getByRole('region', { name: 'Artículos de la orden', exact: true }).focus();
    await expect(page.getByRole('region', { name: 'Artículos de la orden', exact: true })).toBeFocused();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    const axe = await new AxeBuilder({ page }).analyze();
    expect(axe.violations.filter(item => item.impact === 'serious' || item.impact === 'critical')).toEqual([]);
    expect(methods.every(method => method === 'GET')).toBe(true);
  });
}

test('detail retains its generic accessible heading during loading, failure and absent data', async ({ page }) => {
  await mockSession(page, 'customer', [], []);
  let release!: () => void;
  const pending = new Promise<void>(resolve => { release = resolve; });
  await page.route('**/api/v1/customer/orders/101', async route => {
    await pending;
    await route.fulfill({ status: 503, json: {} });
  });
  await page.goto('/customer/orders/101');
  const heading = page.getByRole('heading', { name: 'Detalle del pedido', exact: true });
  await expect(heading).toBeVisible();
  await expect(page.locator('h1')).toHaveCount(1);
  release();
  await expect(page.getByRole('button', { name: /Reintentar/i })).toBeVisible();
  await expect(heading).toBeVisible();
  await page.route('**/api/v1/customer/orders/101', route => route.fulfill({ status: 404, json: {} }));
  await page.reload();
  await expect(heading).toBeVisible();
  await expect(page.locator('section[aria-labelledby="order-detail-title"]')).toBeVisible();
});

test('buyer empty results distinguish filters, account and later pages without masking errors', async ({ page }) => {
  await mockSession(page, 'customer', [], []);
  await page.route('**/api/v1/customer/orders?*', route => {
    const query = new URL(route.request().url()).searchParams;
    const later = query.get('page') === '1';
    return route.fulfill({ json: envelope({ items: later || query.has('orderStatus') ? [] : [detail],
      page: later ? 1 : 0, size: 25, total: later ? 25 : query.has('orderStatus') ? 0 : 26,
      truncated: !later && !query.has('orderStatus') }) });
  });
  await page.goto('/customer/orders');
  await page.getByRole('button', { name: 'Siguiente', exact: true }).click();
  await expect(page.getByText('No hay pedidos en esta página. Volvé a la anterior.', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Anterior', exact: true })).toBeEnabled();
  await page.getByRole('combobox', { name: 'Estado de orden', exact: true }).selectOption({ label: OrderStatus.Paid.label });
  await expect(page.getByText('No encontramos pedidos con esos filtros.', { exact: true })).toBeVisible();
  await page.route('**/api/v1/customer/orders**', route => route.fulfill({ json: envelope({ items: [], page: 0, size: 25, total: 0, truncated: false }) }));
  await page.reload();
  await expect(page.getByText('Todavía no tenés pedidos.', { exact: true })).toBeVisible();
  let release!: () => void;
  const pending = new Promise<void>(resolve => { release = resolve; });
  await page.route('**/api/v1/customer/orders**', async route => {
    await pending;
    await route.fulfill({ status: 503, json: {} });
  });
  await page.reload();
  await expect(page.getByRole('region', { name: 'Mis pedidos', exact: true }).locator('.status--loading')).toBeVisible();
  await expect(page.getByText('Todavía no tenés pedidos.', { exact: true })).toHaveCount(0);
  release();
  await expect(page.getByRole('button', { name: /Reintentar/i })).toBeVisible();
  await expect(page.getByText('Todavía no tenés pedidos.', { exact: true })).toHaveCount(0);
});

test('buyer loading and failed refresh hide stale results and retain disabled pagination', async ({ page }) => {
  await mockSession(page, 'customer', [], []);
  await page.goto('/customer/orders');
  const region = page.getByRole('region', { name: 'Mis pedidos', exact: true });
  const pagination = region.getByRole('navigation', { name: 'Páginas de órdenes', exact: true });
  const count = region.getByText('Página 1 · 26 órdenes', { exact: true });
  const truncated = region.getByText('Se muestran los resultados de esta página. Hay más órdenes.', { exact: true });
  await expect(pagination).toBeVisible();
  await expect(count).toBeVisible();
  await expect(truncated).toBeVisible();
  let release!: () => void;
  const pending = new Promise<void>(resolve => { release = resolve; });
  await page.route('**/api/v1/customer/orders**', async route => {
    await pending;
    await route.fulfill({ status: 503, json: {} });
  });
  await region.getByRole('combobox', { name: 'Estado de orden', exact: true }).selectOption({ label: OrderStatus.Paid.label });
  await expect(region.locator('.status--loading')).toBeVisible();
  await expect(pagination).toBeVisible();
  await expect(pagination.getByRole('button', { name: 'Anterior', exact: true })).toHaveAttribute('aria-disabled', 'true');
  await expect(pagination.getByRole('button', { name: 'Siguiente', exact: true })).toHaveAttribute('aria-disabled', 'true');
  await expect(count).toHaveCount(0);
  await expect(truncated).toHaveCount(0);
  await expect(region.getByText(/Página \d+ · \d+ órdenes/)).toHaveCount(0);
  release();
  await expect(region.getByRole('button', { name: /Reintentar/i })).toBeVisible();
  await expect(pagination).toBeVisible();
  await expect(pagination.getByRole('button', { name: 'Anterior', exact: true })).toHaveAttribute('aria-disabled', 'true');
  await expect(pagination.getByRole('button', { name: 'Siguiente', exact: true })).toHaveAttribute('aria-disabled', 'true');
  await expect(count).toHaveCount(0);
  await expect(truncated).toHaveCount(0);
  await expect(region.getByText(/Página \d+ · \d+ órdenes/)).toHaveCount(0);
});

test('operator order pages use USER reads and preserve safe detail projection', async ({ page }) => {
  const reads: URL[] = []; const methods: string[] = [];
  await mockSession(page, 'user', reads, methods);
  await page.goto('/user/orders');
  await expect(page.getByRole('link', { name: '101', exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Siguiente', exact: true }).click();
  await expect(page.getByRole('link', { name: '102', exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Anterior', exact: true }).click();
  await page.getByRole('link', { name: '101', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Fulfillment 101', exact: true })).toBeVisible();
  await expect(page.getByText('ORD-101', { exact: true })).toBeVisible();
  await expect(page.locator('body')).not.toContainText('INTERNAL-SECRET');
  expect(reads.every((url) => url.pathname.includes('/user/orders'))).toBe(true);
  expect(methods.every((method) => method === 'GET')).toBe(true);
});

for (const [label, fields, total] of [
  ['moneda ausente', {currency: undefined}, 'Moneda no disponible'],
  ['moneda futura', {currency: 'FUTURE'}, 'Moneda no disponible'],
  ['total ausente', {total: undefined}, 'Importe no disponible'],
  ['total malformado', {total:'0'}, 'Importe no disponible'],
  ['cero histórico', {total:0}, 'ARS 0,00'],
] as const) {
  test('contrato HTTP del pedido: ' + label, async ({page}) => {
    await mockSession(page, 'customer', [], []);
    await page.route('**/api/v1/customer/orders/101', route => route.fulfill({json:envelope({...detail,...fields})}));
    await page.goto('/customer/orders/101');
    const facts = page.getByRole('region', {name:'Datos históricos de la orden'});
    await expect(facts.locator('dt').filter({hasText:/^Total$/}).locator('xpath=following-sibling::dd[1]')).toHaveText(total);
    await expect(page.locator('aside.sc-summary .sc-price')).toHaveText('Total del pedido ' + total);
    if (total === 'Moneda no disponible') {
      await expect(page.getByRole('table', {name:'Artículos de la orden'})).not.toContainText(/ARS|FUTURE|90,00/);
    }
    await expect(page.getByText('Calle 123', {exact:true})).toBeVisible();
  });
}

for (const width of [320,390,768,1440]) {
  test('cart and historical maximum amounts reflow at ' + width, async ({page},info) => {
    await page.setViewportSize({width,height:900});
    await mockSession(page,'customer',[],[]);
    const amount = 999999999999.99;
    const formatted = 'ARS 999.999.999.999,99';
    const line = {...detail.lines[0],originalUnitPrice:amount,effectiveUnitPrice:amount};
    await page.route('**/api/v1/customer/cart',route => route.fulfill({json:envelope({
      revision:'a'.repeat(64),currency:'ARS',lines:[line],deliveryOptions:[],
    })}));
    await page.route('**/api/v1/customer/orders/101',route => route.fulfill({json:envelope({
      ...detail,total:amount,subtotal:amount,shippingCost:0,lines:[line],
    })}));
    for (const url of ['/cart','/customer/orders/101']) {
      await page.goto(url);
      const summary = page.locator('aside.sc-summary .sc-price--hero');
      await expect(summary).toContainText(formatted);
      await expect(page.getByRole('columnheader',{name:'Precio unitario',exact:true})).toBeVisible();
      await expect(page.getByRole('table').getByRole('cell',{name:formatted,exact:true}).first()).toBeVisible();
      await page.getByRole('table').locator('..').focus();
      await expect(page.getByRole('table').locator('..')).toBeFocused();
      await expect.poll(()=>page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);
      expect(await summary.evaluate(node => node.scrollWidth <= node.clientWidth)).toBe(true);
      expect(await summary.evaluate(node => {
        const text = Array.from(node.childNodes).find(child=>child.textContent?.includes('999.999.999.999,99'));
        if (!text) return false;
        const start = text.textContent!.indexOf('999.999.999.999,99');
        const range = document.createRange();
        range.setStart(text,start);
        range.setEnd(text,start + '999.999.999.999,99'.length);
        const rects = range.getClientRects();
        const bounds = node.getBoundingClientRect();
        return rects.length === 1 && rects[0].left >= bounds.left - 1 && rects[0].right <= bounds.right + 1;
      })).toBe(true);
      await page.screenshot({path:info.outputPath((url==='/cart'?'cart':'order') + '-' + width + '.png'),fullPage:true});
      const axe = await new AxeBuilder({page}).analyze();
      expect(axe.violations.filter(item=>item.impact==='serious'||item.impact==='critical')).toEqual([]);
    }
  });
}

test('order lines distinguish identically named products by historical SKU and unit price', async ({page}) => {
  await mockSession(page,'customer',[],[]);
  const first = detail.lines[0];
  await page.route('**/api/v1/customer/orders/101', route => route.fulfill({json:envelope({
    ...detail, lines:[first, {...first, sku:'SKU-102', quantity:2, originalUnitPrice:41.15, effectiveUnitPrice:41.15}],
  })}));
  await page.goto('/customer/orders/101');
  const table = page.getByRole('table',{name:'Artículos de la orden'});
  for(const [sku,qty,amount] of [[first.sku,'1','ARS 90,00'],['SKU-102','2','ARS 41,15']]) {
    const row = table.getByRole('row').filter({has:page.getByText('SKU ' + sku,{exact:true})});
    await expect(row.getByText(first.name,{exact:true})).toBeVisible();
    await expect(row.getByRole('cell').nth(1)).toHaveText(qty);
    await expect(row.getByRole('cell').nth(2)).toHaveText(amount);
  }
});

for (const width of [320,390,768,1440]) {
  test('current cart amounts precede promotion details at ' + width, async ({page}, info) => {
    await mockSession(page, 'customer', [], []);
    await page.setViewportSize({width,height:900});
    const regular = detail.lines[0];
    const discounted = {...regular, sku:'SKU-102', quantity:2, originalUnitPrice:100, effectiveUnitPrice:75,
      discountAmount:25, offerRef:'PROMO-102'};
    await page.route('**/api/v1/customer/cart',route=>route.fulfill({json:envelope({
      revision:'a'.repeat(64),currency:'ARS',deliveryOptions:[],lines:[regular,discounted],
    })}));
    await page.goto('/cart');
    const region = page.getByRole('region',{name:'Productos del carrito'});
    const table = region.getByRole('table');
    await expect(table.getByRole('columnheader')).toHaveText([
      'SKU / nombre','Precio unitario','Subtotal','Cantidad','Precio original unitario','Descuento unitario',
    ]);
    for (const [sku,unit,subtotal,original,discount] of [
      [regular.sku,'ARS 90,00','ARS 90,00','ARS 90,00','ARS 0,00'],
      [discounted.sku,'ARS 75,00','ARS 150,00','ARS 100,00','ARS 25,00'],
    ]) {
      const cells = table.getByRole('row').filter({has:page.getByText(sku,{exact:true})}).getByRole('cell');
      await expect(cells.nth(1)).toHaveText(unit);
      await expect(cells.nth(2)).toHaveText(subtotal);
      await expect(cells.nth(4)).toHaveText(original);
      await expect(cells.nth(5)).toHaveText(discount);
      for (const primary of [cells.nth(1),cells.nth(2)]) {
        expect(await primary.evaluate(cell=>{
          const bounds = cell.closest('[role=region]')!.getBoundingClientRect();
          const text = document.createRange();
          text.selectNodeContents(cell);
          return Array.from(text.getClientRects()).every(rect=>rect.left>=bounds.left && rect.right<=bounds.right);
        })).toBe(true);
      }
    }
    await region.focus();
    await expect(region).toBeFocused();
    await page.screenshot({path:info.outputPath('cart-priority-' + width + '.png'),fullPage:true});
    if (await region.evaluate(node=>node.scrollWidth>node.clientWidth)) {
      await region.press('ArrowRight');
      await expect.poll(()=>region.evaluate(node=>node.scrollLeft)).toBeGreaterThan(0);
    }
    await expect(region).toBeFocused();
    expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);
  });
}
