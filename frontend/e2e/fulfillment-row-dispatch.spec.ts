import { expect, Page, test } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { RmaStatus, RmaTransition, ShipmentStatus, ShipmentTransition } from '../src/app/domain/order/commerce-states';
import { FulfillmentOperation, FulfillmentTransportState } from '../src/app/features/admin/fulfillment-operation';

const envelope = (data: unknown) => ({ code: 200, data, message: null, errorCode: null, retryable: null, traceId: null });
const unavailable = { state: 'UNAVAILABLE', value: null, reason: 'SOURCE_MISSING' };
function order(id: string, shipmentStatus = 'PREPARING') {
  return {
    id, orderNumber: 'ORD-' + id, createdAt: '2026-11-08T10:00:00Z', updatedAt: '2026-11-08T11:00:00Z',
    orderStatus: 'PAID', paymentStatus: 'APPROVED', shipmentStatus, tracking: null,
    rmaStatus: 'NONE', fulfillmentEligibility: 'ELIGIBLE', shipmentAction: shipmentStatus === 'PREPARING' ? 'SHIPPED' : 'DELIVERED',
    rmaAction: null, currency: 'ARS', subtotal: 90, shippingCost: 10, total: 100,
    deliveryDecision: { state: 'LEGACY_MISSING_BLOCK', value: null },
    lines: [], buyerName: unavailable, buyerEmail: unavailable,
    payment: { state: 'KNOWN', value: 'APPROVED', reason: null }, delivery: unavailable, timeline: unavailable,
    returnEligibility: 'ELIGIBLE',
  };
}

async function fixture(page: Page, holdB = false) {
  const orders = new Map([['101', order('101')], ['102', order('102')]]);
  const writes: { id: string; status: string; tracking: string | null }[] = [];
  let releaseA: (() => void) | undefined;
  const heldA = new Promise<void>((resolve) => { releaseA = resolve; });
  let releaseB!: () => void;
  const heldB = new Promise<void>((resolve) => { releaseB = resolve; });
  let csrf = 'csrf-1';
  await page.route('**/api/v1/**', async (route) => {
    const path = new URL(route.request().url()).pathname;
    if (path.endsWith('/internal/me')) return route.fulfill({ json: envelope({ id: 'operator-1', roles: ['OPERATOR'] }) });
    if (path.endsWith('/internal/auth/csrf')) return route.fulfill({ json: envelope({}), headers: { 'X-CSRF-Token': csrf } });
    if (path.endsWith('/catalog/categories')) return route.fulfill({ json: envelope([]) });
    if (path.endsWith('/health')) return route.fulfill({ json: envelope({ status: 'UP' }) });
    if (path === '/api/v1/user/orders') return route.fulfill({ json: envelope({ items: [...orders.values()], page: 0, size: 25, total: 2, truncated: false }) });
    const match = /^\/api\/v1\/user\/orders\/(101|102)(?:\/(shipments))?$/.exec(path);
    if (match && route.request().method() === 'GET') return route.fulfill({ json: envelope(orders.get(match[1])) });
    if (match?.[2] && route.request().method() === 'POST') {
      const data = route.request().postDataJSON() as { status: string; tracking: string | null };
      writes.push({ id: match[1], status: data.status, tracking: data.tracking });
      expect(route.request().headers()['x-csrf-token']).toBe(csrf);
      const changed = { ...orders.get(match[1])!, shipmentStatus: 'SHIPPED', shipmentAction: 'DELIVERED', tracking: data.tracking };
      orders.set(match[1], changed);
      csrf = 'csrf-' + (writes.length + 1);
      if (match[1] === '101') await heldA;
      if (match[1] === '102' && holdB) await heldB;
      return route.fulfill({ json: envelope(changed), headers: { 'X-CSRF-Token': csrf } });
    }
    return route.fulfill({ status: path.endsWith('/me') ? 401 : 503, json: {} });
  });
  return { orders, writes, releaseA: () => releaseA?.(), releaseB, setCsrf: (token: string) => { csrf = token; } };
}

for (const width of [320, 390, 1440]) {
  test(`USER fulfillment keeps B queued and preserves focus at ${width}px`, async ({ page }, testInfo) => {
    await page.setViewportSize({ width, height: 900 });
    const f = await fixture(page);
    await page.goto('/user/orders');
    const a = page.locator('tr[data-order-id="101"]');
    const b = page.locator('tr[data-order-id="102"]');
    const aButton = a.getByRole('button', { name: 'Enviar' });
    const bButton = b.getByRole('button', { name: 'Enviar' });
    const trackingA = a.getByRole('textbox', { name: 'Tracking de la orden 101' });
    const trackingB = b.getByRole('textbox', { name: 'Tracking de la orden 102' });
    await trackingA.fill('TRACK-A');
    await trackingB.fill('TRACK-B');
    for (const input of [trackingA, trackingB]) {
      expect((await input.boundingBox())?.width).toBeGreaterThanOrEqual(160);
      expect(await input.inputValue()).toMatch(/^TRACK-[AB]$/);
    }
    await trackingB.scrollIntoViewIfNeeded();
    const regionBox = (await page.locator('.sc-table-wrap').boundingBox())!;
    for (const input of [trackingA, trackingB]) {
      const box = (await input.boundingBox())!;
      expect(box.x).toBeGreaterThanOrEqual(regionBox.x);
      expect(box.x + box.width).toBeLessThanOrEqual(regionBox.x + regionBox.width);
    }
    await page.screenshot({ path: testInfo.outputPath(`tracking-${width}.png`), fullPage: true });
    await aButton.focus();
    await page.keyboard.down('Enter');
    await page.keyboard.press('Enter');
    await expect(aButton).toBeDisabled();
    await expect(a.locator('[role="status"]')).toContainText('Enviando');
    await expect.poll(() => page.evaluate(() => document.activeElement?.id)).toBe('fulfillment-status-101');
    await page.keyboard.up('Enter');
    await bButton.click();
    await expect(b.locator('[role="status"]')).toContainText('En cola');
    await page.screenshot({ path: testInfo.outputPath(`queued-${width}.png`), fullPage: true });
    expect(f.writes).toEqual([{ id: '101', status: 'SHIPPED', tracking: 'TRACK-A' }]);
    await expect.poll(() => page.evaluate(() => document.activeElement?.id)).toBe('fulfillment-status-102');
    f.releaseA();
    await expect.poll(() => f.writes.length).toBe(2);
    await expect.poll(() => page.evaluate(() => document.activeElement?.id)).toBe('fulfillment-status-102');
    expect(f.writes[1]).toEqual({ id: '102', status: 'SHIPPED', tracking: 'TRACK-B' });
    await expect(a.getByText('Enviado')).toBeVisible();
    await expect(b.getByText('Enviado')).toBeVisible();
    await page.screenshot({ path: testInfo.outputPath(`completed-${width}.png`), fullPage: true });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
    const result = await new AxeBuilder({ page }).analyze();
    expect(result.violations.filter((item) => item.impact === 'serious' || item.impact === 'critical')).toEqual([]);
  });
}

test('Packed and RMA read failures describe the retry control until recovery', async ({ page }) => {
  await fixture(page);
  const packed = { ...order('101', ShipmentStatus.Pending.wire), shipmentAction: ShipmentTransition.Packed.wire, rmaAction: null };
  const returned = { ...order('102', ShipmentStatus.Delivered.wire), shipmentAction: null, rmaAction: RmaTransition.Received.wire };
  const rows = new Map([['101', packed], ['102', returned]]);
  const detailReads = new Map<string, number>();
  const writes = new Map<string, number>();
  await page.route(url => url.pathname === '/api/v1/user/orders', route => route.fulfill({
    json: envelope({ items: [...rows.values()], page: 0, size: 25, total: 2, truncated: false }),
  }));
  await page.route(url => /^\/api\/v1\/user\/orders\/(101|102)(?:\/(?:shipments|rma))?$/.test(url.pathname), route => {
    const id = new URL(route.request().url()).pathname.split('/')[5];
    if (route.request().method() === 'POST') {
      writes.set(id, (writes.get(id) ?? 0) + 1);
      return route.fulfill({ status: 503, json: {} });
    }
    const count = (detailReads.get(id) ?? 0) + 1;
    detailReads.set(id, count);
    return count === 1 ? route.fulfill({ status: 503, json: {} })
      : route.fulfill({ json: envelope(rows.get(id)) });
  });
  await page.goto('/user/orders');
  for (const [id, action] of [['101', ShipmentTransition.Packed.label], ['102', RmaTransition.Received.label]] as const) {
    const row = page.locator(`tr[data-order-id="${id}"]`);
    await row.getByRole('button', { name: action }).click();
    const retry = row.getByRole('button', { name: 'Volver a consultar' });
    await expect(retry).toHaveAccessibleDescription(/Error del API. Intentá de nuevo/);
    await retry.click();
    await expect(retry).toHaveCount(0);
    await expect(row.getByText('Error del API. Intentá de nuevo.')).toHaveCount(0);
    await expect(row.locator('[role="status"]')).toContainText('Sin aplicar; podés volver a intentar');
    expect(writes.get(id)).toBe(1);
    await row.getByRole('button', { name: action }).click();
    expect(writes.get(id)).toBe(2);
  }
});

test('a fast authoritative GET reports an already applied shipment and RMA without another POST', async ({ page }) => {
  await fixture(page);
  const rows = new Map([
    ['101', { ...order('101', ShipmentStatus.Pending.wire), shipmentAction: ShipmentTransition.Packed.wire, rmaAction: null }],
    ['102', { ...order('102', ShipmentStatus.Delivered.wire), shipmentAction: null, rmaAction: RmaTransition.Received.wire }],
  ]);
  const writes = new Map<string, number>();
  await page.route(url => url.pathname === '/api/v1/user/orders', route => route.fulfill({
    json: envelope({ items: [...rows.values()], page: 0, size: 25, total: 2, truncated: false }),
  }));
  await page.route(url => /^\/api\/v1\/user\/orders\/(101|102)(?:\/(?:shipments|rma))?$/.test(url.pathname), route => {
    const id = new URL(route.request().url()).pathname.split('/')[5];
    if (route.request().method() === 'POST') {
      writes.set(id, (writes.get(id) ?? 0) + 1);
      const prior = rows.get(id)!;
      rows.set(id, id === '101'
        ? { ...prior, shipmentStatus: ShipmentStatus.Preparing.wire, shipmentAction: ShipmentTransition.Shipped.wire }
        : { ...prior, rmaStatus: RmaStatus.ReturnReceived.wire, rmaAction: null });
      return route.fulfill({ status: 503, json: {} });
    }
    return route.fulfill({ json: envelope(rows.get(id)) });
  });
  await page.goto('/user/orders');
  for (const [id, action] of [['101', ShipmentTransition.Packed.label], ['102', RmaTransition.Received.label]] as const) {
    const row = page.locator(`tr[data-order-id="${id}"]`);
    await row.getByRole('button', { name: action }).click();
    await expect(row.locator('[role="status"]')).toContainText('Cambio aplicado; estado actualizado');
    expect(writes.get(id)).toBe(1);
    await expect(row.getByRole('button', { name: action })).toHaveCount(0);
  }
  await expect(page.locator('tr[data-order-id="101"]').getByRole('button', { name: ShipmentTransition.Shipped.label })).toBeVisible();
});

test('a new page never exposes old B while A is pending, even if the page GET fails', async ({ page }) => {
  const f = await fixture(page);
  let releasePage!: () => void;
  const heldPage = new Promise<void>((resolve) => { releasePage = resolve; });
  await page.route(url => url.pathname === '/api/v1/user/orders', async route => {
    const selectedPage = new URL(route.request().url()).searchParams.get('page');
    if (selectedPage === '1') { await heldPage; return route.fulfill({ status: 503, json: {} }); }
    return route.fulfill({ json: envelope({
      items: [order('101'), order('102')], page: 0, size: 25, total: 26, truncated: true,
    }) });
  });
  await page.goto('/user/orders');
  await page.locator('tr[data-order-id="101"]').getByRole('button', { name: ShipmentTransition.Shipped.label }).click();
  const pageRequest = page.waitForRequest(request => new URL(request.url()).pathname === '/api/v1/user/orders'
    && new URL(request.url()).searchParams.get('page') === '1');
  await page.getByRole('button', { name: 'Siguiente' }).click();
  await pageRequest;
  await expect(page.locator('tr[data-order-id="102"]')).toHaveCount(0);
  releasePage();
  await expect(page.getByText('Error del API. Intentá de nuevo.')).toBeVisible();
  await expect(page.locator('tr[data-order-id="102"]')).toHaveCount(0);
  f.releaseA();
  await expect.poll(() => f.writes.length).toBe(1);
  expect(f.writes.map((write) => write.id)).toEqual(['101']);
});

test('B keeps its admitted snapshot through queueing, a committed background GET and page return', async ({ page }) => {
  const f = await fixture(page, true);
  let background = false;
  await page.route(url => url.pathname === '/api/v1/user/orders', async route => {
    const selectedPage = Number(new URL(route.request().url()).searchParams.get('page') ?? 0);
    // A's completion starts a background GET before B's response arrives. Wait
    // until B commits so this GET deterministically observes its newer state.
    if (background && selectedPage === 0) await expect.poll(() => f.writes.length).toBe(2);
    return route.fulfill({ json: envelope({
      items: selectedPage === 0 ? [...f.orders.values()] : [],
      page: selectedPage, size: 25, total: 26, truncated: selectedPage === 0,
    }) });
  });
  await page.goto('/user/orders');
  const b = page.locator('tr[data-order-id="102"]');
  const tracking = b.getByRole('textbox', { name: 'Tracking de la orden 102' });
  const send = b.getByRole('button', { name: ShipmentTransition.Shipped.label, exact: true });
  await tracking.fill('TRACK-B-FROZEN');
  await page.locator('tr[data-order-id="101"]').getByRole('button', { name: ShipmentTransition.Shipped.label }).click();
  await send.click();
  await expect(b.locator('[role="status"]')).toContainText(FulfillmentOperation.Queued.label);
  await expect(tracking).toBeDisabled();
  await expect(tracking).toHaveValue('TRACK-B-FROZEN');
  expect(f.writes).toHaveLength(1);

  await page.getByRole('button', { name: 'Siguiente' }).click();
  await expect(b).toHaveCount(0);
  await page.getByRole('button', { name: 'Anterior' }).click();
  await expect(b.locator('[role="status"]')).toContainText(FulfillmentOperation.Queued.label);
  await expect(send).toBeDisabled();
  await expect(tracking).toBeDisabled();
  await expect(tracking).toHaveValue('TRACK-B-FROZEN');
  background = true;
  const refreshed = page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/user/orders');
  f.releaseA();
  await refreshed;
  await expect.poll(() => f.writes.length).toBe(2);
  await expect(page.getByRole('button', { name: 'Siguiente' })).toBeEnabled();
  expect(f.orders.get('102')?.shipmentStatus).toBe(ShipmentStatus.Shipped.wire);
  await expect(b.locator('[role="status"]')).toContainText(FulfillmentOperation.Sending.label);
  await expect(b.getByText(ShipmentStatus.Preparing.label, { exact: true })).toBeVisible();
  await expect(send).toBeDisabled();
  await expect(tracking).toHaveValue('TRACK-B-FROZEN');
  await expect(b.getByRole('button', { name: ShipmentTransition.Delivered.label, exact: true })).toHaveCount(0);

  await page.getByRole('button', { name: 'Siguiente' }).click();
  await expect(b).toHaveCount(0);
  await page.getByRole('button', { name: 'Anterior' }).click();
  await expect(b.locator('[role="status"]')).toContainText(FulfillmentOperation.Sending.label);
  await expect(b.getByText(ShipmentStatus.Preparing.label, { exact: true })).toBeVisible();
  await expect(send).toBeDisabled();
  await expect(tracking).toBeDisabled();
  await expect(tracking).toHaveValue('TRACK-B-FROZEN');
  expect(f.writes[1]).toEqual({ id: '102', status: ShipmentTransition.Shipped.wire, tracking: 'TRACK-B-FROZEN' });

  f.releaseB();
  await expect(b.getByText(ShipmentStatus.Shipped.label, { exact: true })).toBeVisible();
  await expect(b.getByRole('button', { name: ShipmentTransition.Delivered.label, exact: true })).toBeEnabled();
  await expect(tracking).toHaveCount(0);
  expect(f.writes).toHaveLength(2);
});

test('manual session renewal announces progress and retains focus without repeated activation', async ({ page }) => {
  const f = await fixture(page);
  let recovery = false;
  let probes = 0;
  let releaseProbe!: () => void;
  const heldProbe = new Promise<void>(resolve => { releaseProbe = resolve; });
  await page.route(url => url.pathname.endsWith('/internal/auth/csrf'), async route => {
    if (!recovery) return route.fulfill({ json: envelope({}), headers: { 'X-CSRF-Token': 'csrf-1' } });
    if (++probes === 1) return route.fulfill({ status: 503, json: {} });
    await heldProbe;
    return route.fulfill({ json: envelope({}), headers: { 'X-CSRF-Token': 'csrf-2' } });
  });
  // Lose A's response after admission while preserving its committed state.
  await page.route(url => url.pathname === '/api/v1/user/orders/101/shipments', async route => {
    f.writes.push({ id: '101', ...route.request().postDataJSON() });
    f.orders.set('101', { ...order('101', ShipmentStatus.Shipped.wire), shipmentAction: ShipmentTransition.Delivered.wire });
    await heldA;
    return route.fulfill({ status: 503, json: {} });
  });
  let releaseA!: () => void;
  const heldA = new Promise<void>(resolve => { releaseA = resolve; });
  await page.goto('/user/orders');
  await page.locator('tr[data-order-id="101"]').getByRole('button', { name: ShipmentTransition.Shipped.label }).click();
  await page.locator('tr[data-order-id="102"]').getByRole('button', { name: ShipmentTransition.Shipped.label }).click();
  recovery = true;
  releaseA();
  const resume = page.getByRole('button', { name: 'Reanudar la sesión', exact: true });
  await expect(resume).toBeVisible();
  expect(f.writes.map(write => write.id)).toEqual(['101']);
  await resume.focus();
  await page.keyboard.down('Enter');
  const status = page.locator('#fulfillment-transport-status');
  await expect(status).toHaveText(FulfillmentTransportState.Renewing.label);
  await expect(status).toBeFocused();
  await expect(resume).toHaveCount(0);
  await page.keyboard.press('Enter');
  await page.keyboard.press('Space');
  await page.keyboard.up('Enter');
  await expect.poll(() => probes).toBe(2);
  expect(f.writes.map(write => write.id)).toEqual(['101']);
  await expect(page.locator('tr[data-order-id="102"] [role="status"]')).toContainText(FulfillmentOperation.Queued.label);
  f.setCsrf('csrf-2');
  releaseProbe();
  await expect(status).toHaveText(FulfillmentTransportState.Ready.label);
  await expect(status).toBeFocused();
  await expect.poll(() => f.writes.length).toBe(2);
  expect(probes).toBe(2);
  expect(f.writes.map(write => write.id)).toEqual(['101', '102']);
});

test('delivered and Unknown rows without transitions announce no available actions', async ({ page }) => {
  const f = await fixture(page);
  const rows = [ShipmentStatus.Delivered, ShipmentStatus.Unknown].map((state, index) => ({
    ...order(String(101 + index), state.wire), shipmentAction: null, rmaAction: null,
  }));
  await page.route(url => url.pathname === '/api/v1/user/orders', route => route.fulfill({
    json: envelope({ items: rows, page: 0, size: 25, total: rows.length, truncated: false }),
  }));
  await page.goto('/user/orders');
  for (const item of rows) {
    const row = page.locator(`tr[data-order-id="${item.id}"]`);
    await expect(row.locator('[role="status"]')).toHaveText(`Orden ${item.id}: ${FulfillmentOperation.NoAction.label}`);
    await expect(row.locator('[role="status"]')).not.toContainText(FulfillmentOperation.Available.label);
    await expect(row.getByRole('button')).toHaveCount(0);
    await expect(row.getByRole('textbox')).toHaveCount(0);
  }
  expect(f.writes).toEqual([]);
});
