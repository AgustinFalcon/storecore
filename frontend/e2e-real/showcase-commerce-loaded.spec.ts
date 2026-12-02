import { CartCurrency } from '../src/app/domain/cart/cart-currency';
import { VariantPriceCommand, isArsAmount } from '../src/app/domain/catalog/variant-price';
import { randomUUID } from 'node:crypto';
import { DeliveryMode, DeliveryQuote } from '../src/app/domain/cart/delivery';
import { readFileSync } from 'node:fs';
import { expect, test, type Page } from '@playwright/test';
import { database } from './support/fixtures';
import { CommerceDispositionState, CommercePaymentState, CommerceShipmentState } from './support/commerce-states';
import { mapCustomerOrder } from '../src/app/data/mappers/http-mappers';
import { CustomerOrderIdentity } from '../src/app/features/orders/customer-order-identity';

interface ScenarioReceipt {
  readonly key: string; readonly orderId: string; readonly sku: string; readonly quantity: number;
  readonly deliveryMode: string; readonly paymentStatus: string; readonly shipmentStatus: string; readonly rmaStatus: string; readonly total: string;
}
interface CommerceReceipt { readonly schemaVersion: number; readonly evidence: string; readonly scenarios: readonly ScenarioReceipt[]; readonly digest: string; }

function receipt(): CommerceReceipt {
  const path = process.env['STORECORE_SHOWCASE_COMMERCE_RECEIPT'];
  if (!path) throw new Error('STORECORE_SHOWCASE_COMMERCE_RECEIPT_REQUIRED');
  const value = JSON.parse(readFileSync(path, 'utf8')) as CommerceReceipt;
  expect(value.schemaVersion).toBe(1);
  expect(value.evidence).toBe('REAL_BACKEND_LOCAL_PROVIDER');
  expect(value.scenarios).toHaveLength(9);
  expect(new Set(value.scenarios.map(row => row.orderId)).size).toBe(9);
  expect(value.scenarios.every(row => /^\d+$/.test(row.orderId))).toBe(true);
  return value;
}

async function login(page: Page, realm: 'customer' | 'internal', email: string, password: string): Promise<void> {
  const response = await page.request.post(`/api/v1/${realm}/auth/login`, { headers: { Origin: 'https://localhost:4301' }, data: { email, password } });
  expect(response.status()).toBe(200);
}

test('full ferreteria catalog, merchandising and shopper surfaces render populated data', async ({ page }) => {
  await page.goto('/');
  await expect(page.getByRole('heading', { name: 'Herramientas para hacer el trabajo bien', exact: true })).toBeVisible();
  await page.goto('/catalog');
  await expect(page.getByRole('heading', { name: 'Catálogo', exact: true })).toBeVisible();
  await expect(page.getByText('Amoladora angular 850W 115 mm', { exact: true }).first()).toBeVisible();
  await page.getByRole('textbox', { name: 'Búsqueda', exact: true }).fill('Taladro percutor');
  await page.getByRole('main').getByRole('button', { name: 'Buscar', exact: true }).click();
  await expect(page.getByText('Taladro percutor inalámbrico 18V', { exact: true }).first()).toBeVisible();
  const [first, second] = await Promise.all([page.request.get('/api/v1/catalog?page=0&size=50'), page.request.get('/api/v1/catalog?page=1&size=50')]);
  expect(first.status()).toBe(200); expect(second.status()).toBe(200);
  const pages = [(await first.json()).data, (await second.json()).data];
  expect(pages[0].total).toBe(80);
  expect(pages.flatMap(value => value.items)).toHaveLength(80);
});

test('buyer sees all nine real orders and every populated detail survives reload', async ({ page }) => {
  const data = receipt();
  await login(page, 'customer', 'showcase.commerce@storecore.invalid', 'StoreCore-commerce-2026!');
  const orders = await page.request.get('/api/v1/customer/orders?page=0&size=25');
  expect(orders.status()).toBe(200);
  const body = (await orders.json()).data;
  expect(body.total).toBe(9);
  expect(new Set(body.items.map((row: { id: string }) => String(row.id)))).toEqual(new Set(data.scenarios.map(row => row.orderId)));
  await page.goto('/customer/orders');
  await expect(page.getByRole('heading', { name: 'Mis pedidos', exact: true })).toBeVisible();
  for (const scenario of data.scenarios) {
    const detail = await page.request.get(`/api/v1/customer/orders/${scenario.orderId}`);
    expect(detail.status()).toBe(200);
    const snapshot = (await detail.json()).data;
    const title = CustomerOrderIdentity.detailTitle(mapCustomerOrder(snapshot));
    const line = snapshot.lines.find((row: { sku: string }) => row.sku === scenario.sku);
    expect(line).toBeDefined();
    await page.goto(`/customer/orders/${scenario.orderId}`);
    await expect(page.getByRole('heading', { name: title, exact: true })).toBeVisible();
    const item = page.getByRole('row').filter({has:page.getByText('SKU ' + line.sku,{exact:true})});
    await expect(item.getByText(line.name,{exact:true})).toBeVisible();
    await page.reload();
    await expect(page.getByRole('heading', { name: title, exact: true })).toBeVisible();
  }
});

test('administrator sees exact operational distribution and actionable queue', async ({ page }) => {
  const data = receipt();
  await login(page, 'internal', 'cfe-user-admin@example.test', 'ua-fixture-password-2026');
  const response = await page.request.get('/api/v1/user/orders?page=0&size=50');
  expect(response.status()).toBe(200);
  const owned = (await response.json()).data.items.filter((row: { id: string }) => data.scenarios.some(scenario => scenario.orderId === String(row.id)));
  expect(owned).toHaveLength(9);
  expect(owned.filter((row: { paymentStatus: string }) => CommercePaymentState.fromWire(row.paymentStatus) === CommercePaymentState.Approved)).toHaveLength(8);
  expect(owned.filter((row: { shipmentStatus: string }) => CommerceShipmentState.fromWire(row.shipmentStatus) === CommerceShipmentState.Pending)).toHaveLength(2);
  expect(owned.filter((row: { shipmentStatus: string }) => CommerceShipmentState.fromWire(row.shipmentStatus) === CommerceShipmentState.Delivered)).toHaveLength(3);
  expect(owned.filter((row: { shipmentStatus: string }) => CommerceShipmentState.fromWire(row.shipmentStatus) === CommerceShipmentState.ReadyForPickup)).toHaveLength(1);
  expect(owned.filter((row: { shipmentStatus: string }) => CommerceShipmentState.fromWire(row.shipmentStatus) === CommerceShipmentState.PickedUp)).toHaveLength(1);
  await page.goto('/user/orders');
  await expect(page.getByRole('heading', { name: 'Fulfillment', exact: true })).toBeVisible();
  for (const scenario of data.scenarios) await expect(page.getByText(scenario.orderId, { exact: true }).first()).toBeVisible();
});

test('inventory, offers and overview expose the same loaded business graph', async ({ page }) => {
  const data = receipt();
  await login(page, 'internal', 'cfe-user-admin@example.test', 'ua-fixture-password-2026');
  const [inventory, offers, ...overviews] = await Promise.all([
    page.request.get('/api/v1/user/inventory?page=0&size=50'),
    page.request.get('/api/v1/user/offers'),
    ...['TODAY', 'LAST_7_DAYS', 'LAST_30_DAYS'].map(period => page.request.get(`/api/v1/user/overview?period=${period}`)),
  ]);
  expect(inventory.status()).toBe(200); expect(offers.status()).toBe(200);
  for (const overview of overviews) expect(overview.status()).toBe(200);
  const inventoryPage = (await inventory.json()).data;
  expect(inventoryPage.total).toBeGreaterThanOrEqual(80);
  expect(inventoryPage.items).toHaveLength(50);
  expect((await offers.json()).data.length).toBe(12);
  const expectedRevenue = data.scenarios.filter(row => CommercePaymentState.fromWire(row.paymentStatus) === CommercePaymentState.Approved).reduce((sum, row) => sum + Number(row.total), 0);
  const commercePending = data.scenarios.find(row => row.key === 'pending-payment')!.orderId;
  const activeKeys = new Set(['paid-awaiting-preparation', 'preparing', 'shipped', 'ready-for-pickup']);
  const expectedFulfillment = new Set(data.scenarios.filter(row => activeKeys.has(row.key)).map(row => row.orderId));
  for (const response of overviews) {
    const facts = (await response.json()).data;
    expect(facts.accreditedRevenue).toMatchObject({ state: 'KNOWN', value: expectedRevenue });
    expect(facts.orderCount).toMatchObject({ state: 'KNOWN', value: 10 });
    expect(facts.pendingPayments.totalCount).toBe(2);
    expect(new Set(facts.pendingPayments.items.map((row: { orderId: number }) => String(row.orderId))).has(commercePending)).toBe(true);
    expect(facts.fulfillment.totalCount).toBe(4);
    expect(new Set(facts.fulfillment.items.map((row: { orderId: number }) => String(row.orderId)))).toEqual(expectedFulfillment);
  }
  await page.goto('/user/inventory');
  await expect(page.getByRole('heading', { name: 'Inventario WEB', exact: true })).toBeVisible();
  await page.goto('/user/home');
  await expect(page.getByRole('heading', { name: 'Resumen operativo', exact: true })).toBeVisible();
});

test('mixed return is confirmed once and only one unit returns to sellable stock', async ({ page }) => {
  const scenario = receipt().scenarios.find(row => row.key === 'return-closed-mixed');
  expect(scenario).toBeDefined();
  await login(page, 'internal', 'cfe-user-admin@example.test', 'ua-fixture-password-2026');
  const disposition = await page.request.get(`/api/v1/user/orders/${scenario!.orderId}/return-disposition`);
  expect(disposition.status()).toBe(200);
  const value = (await disposition.json()).data;
  expect(CommerceDispositionState.fromWire(value.state)).toBe(CommerceDispositionState.Confirmed);
  expect(value.lines).toHaveLength(1);
  expect(value.lines[0]).toMatchObject({ quantity: 3, restockQuantity: 1, damagedQuantity: 1, rejectedQuantity: 1, damageReason: 'COSMETIC', rejectionReason: 'INCOMPLETE_RETURN' });
  await page.goto(`/user/orders/${scenario!.orderId}`);
  await expect(page.getByRole('heading', { name: `Fulfillment ${scenario!.orderId}`, exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Inspección confirmada', exact: true })).toBeVisible();
});

test('database authority graph has exact scoped counts and quantities', () => {
  const ids = receipt().scenarios.map(row => row.orderId).join(',');
  expect(database(`SELECT count(*) FROM orders WHERE id IN (${ids});`)).toBe('9');
  expect(database(`SELECT count(*) FROM payments WHERE order_id IN (${ids});`)).toBe('9');
  expect(database(`SELECT count(*) FROM payments WHERE order_id IN (${ids}) AND status='${CommercePaymentState.Approved.wire}';`)).toBe('8');
  expect(database(`SELECT count(*) FROM mp_checkout_attempts WHERE order_id IN (${ids});`)).toBe('9');
  expect(database(`SELECT count(*) FROM mp_order_commercial_applications WHERE order_id IN (${ids}) AND transition='PAYMENT_ACCREDITED';`)).toBe('8');
  expect(database(`SELECT count(*)||':'||coalesce(sum(r.quantity),0) FROM inventory_reservations r JOIN orders o ON r.reservation_saga_key=(o.checkout_snapshot->>'reservationSagaKey')::uuid WHERE o.id IN (${ids}) AND r.status='CONSUMED';`)).toBe('8:17');
  expect(database(`SELECT count(*)||':'||coalesce(sum(r.quantity),0) FROM inventory_reservations r JOIN orders o ON r.reservation_saga_key=(o.checkout_snapshot->>'reservationSagaKey')::uuid WHERE o.id IN (${ids}) AND r.status='ACTIVE';`)).toBe('1:2');
  expect(database(`SELECT count(*)||':'||coalesce(sum(quantity_delta),0) FROM inventory_ledger WHERE actor IN (${ids.split(',').map(id => `'MP_ORDERS:${id}'`).join(',')}) AND event_type='SALE';`)).toBe('8:-17');
  expect(database(`SELECT count(*) FROM fulfillment_events e JOIN shipments s ON s.id=e.shipment_id WHERE s.order_id IN (${ids});`)).toBe('17');
  expect(database(`SELECT string_agg(status||':'||amount,',' ORDER BY status) FROM (SELECT status,count(*) amount FROM shipments WHERE order_id IN (${ids}) GROUP BY status) grouped;`)).toBe('DELIVERED:3,PENDING:2,PICKED_UP:1,PREPARING:1,READY_FOR_PICKUP:1,SHIPPED:1');
  expect(database(`SELECT count(*) FROM returns WHERE order_id IN (${ids});`)).toBe('2');
  expect(database(`SELECT count(*) FROM rma_disposition_commands c JOIN returns r ON r.id=c.return_id WHERE r.order_id IN (${ids});`)).toBe('1');
  expect(database(`SELECT count(*)||':'||coalesce(sum(l.quantity_delta),0) FROM inventory_ledger l JOIN return_items i ON i.adjustment_ledger_id=l.id JOIN returns r ON r.id=i.return_id WHERE r.order_id IN (${ids}) AND l.event_type='RMA_RESTOCK';`)).toBe('1:1');
});

test('real SKU quote follows the buyer from the minimum card to the created order', async ({ page, playwright }, info) => {
  const sku = 'SHOW-TALADRO-18V';
  const second = sku + '-KIT';
  const admin = await playwright.request.newContext({baseURL:'https://localhost:4301', ignoreHTTPSErrors:true});
  const headers = {Origin:'https://localhost:4301'};
  try {
    // Earlier showcase scenarios use cfe-user-admin; keep the real login budget intact.
    expect((await admin.post('/api/v1/internal/auth/login', {headers, data:{email:'ua-user-admin@example.test',password:'ua-fixture-password-2026'}})).status()).toBe(200);
    const path = '/api/v1/user/catalog/products/' + sku;
    const product = (await (await admin.get(path)).json()).data;
    const [variant] = product.variants;
    const csrf = (await admin.get('/api/v1/internal/auth/csrf')).headers()['x-csrf-token'];
    expect((await admin.put(path, { headers:{...headers,'X-CSRF-Token':csrf}, data:{
      sku, name:product.name, description:product.description, brand:product.brand, category:product.category,
      images:product.images, productBasePrice:product.productBasePrice, status:product.status,
      variants:[{id:variant.id, sku, name:variant.name, status:variant.status, attributes:variant.attributes},
        {sku:second, name:'Con accesorios', status:variant.status, availableQuantity:5,
          priceCommand:VariantPriceCommand.Override.toWire(product.productBasePrice + 100.25)}],
    }})).status()).toBe(200);
  } finally { await admin.dispose(); }

  const registration = await page.request.post('/api/v1/customer/auth/register', {headers,data:{
    email:'precio-' + randomUUID() + '@example.test', password:'ua-fixture-password-2026', firstName:'Precio', lastName:'Prueba',
  }});
  expect(registration.status()).toBe(201);
  const csrf = (await page.request.get('/api/v1/customer/auth/csrf')).headers()['x-csrf-token'];
  expect((await page.request.post('/api/v1/customer/me/addresses', {headers:{...headers,'X-CSRF-Token':csrf},
    data:{street:'Ejemplo',number:'1',city:'Ciudad',province:'Provincia',postalCode:'1000',isDefault:true}})).status()).toBe(200);
  const money = (amount:number,currency='ARS') => new Intl.NumberFormat('es-AR',{
    style:'currency',currency,currencyDisplay:'code',minimumFractionDigits:2,maximumFractionDigits:2,
  }).format(amount).replace(/\s/g,' ');
  const read = (path:string,method='GET') => page.waitForResponse(r => new URL(r.url()).pathname === path && r.request().method() === method && r.status() === 200);
  await page.goto('/catalog');
  await page.getByRole('textbox',{name:'Búsqueda'}).fill(sku);
  const search = read('/api/v1/catalog');
  await page.getByRole('main').getByRole('button',{name:'Buscar',exact:true}).click();
  const result = (await (await search).json()).data.items.find((p:{sku:string})=>p.sku===sku);
  const cardQuote = result.variants.find((v:{sku:string})=>v.sku===sku).price.price;
  expect(cardQuote.original).toBeGreaterThan(cardQuote.effective);
  const tile = page.locator('sc-product-tile').filter({has:page.getByRole('heading',{name:result.name})});
  await expect(tile.locator('.sc-price')).toContainText('Desde ' + money(cardQuote.effective));
  await expect(tile.locator('s')).toHaveText(money(cardQuote.original));
  const detailRead = read('/api/v1/catalog/products/' + sku);
  await tile.getByRole('link',{name:result.name,exact:true}).last().click();
  const detail = (await (await detailRead).json()).data;
  const chosen = detail.variants.find((v:{sku:string})=>v.sku===second);
  await page.getByRole('combobox',{name:'Variante',exact:true}).selectOption(String(chosen.id));
  await expect(page.locator('.sc-price--hero')).toContainText(money(chosen.price.price.effective));
  await page.getByLabel('Cantidad',{exact:true}).fill('2');
  const change = read('/api/v1/customer/cart/items','PUT');
  await page.getByRole('button',{name:'Agregar al carrito',exact:true}).click();
  const added = await change;
  expect(added.request().postDataJSON()).toEqual({sku:second,quantity:2});
  const cartRead = read('/api/v1/customer/cart');
  await page.getByRole('link',{name:'Ver carrito',exact:true}).click();
  const cart = (await (await cartRead).json()).data;
  expect(CartCurrency.fromWire(cart.currency)).toBe(CartCurrency.Ars);
  const [line] = cart.lines;
  expect(cart.lines).toHaveLength(1);
  expect(line).toMatchObject({sku:second,quantity:2});
  const extended = Math.round(line.effectiveUnitPrice * 100) * line.quantity / 100;
  const row = page.getByRole('row').filter({hasText:second});
  await expect(row.getByRole('cell').nth(1)).toHaveText(money(line.effectiveUnitPrice,cart.currency));
  await expect(row.getByRole('cell').nth(2)).toHaveText(money(extended,cart.currency));
  await expect(page.locator('.sc-summary .sc-price--hero')).toHaveText(money(extended,cart.currency));
  await page.getByRole('link',{name:'Checkout',exact:true}).click();
  const delivery = DeliveryQuote.listFromWire(cart.deliveryOptions).find(option=>option.mode===DeliveryMode.LocalDelivery)!;
  expect(delivery.known).toBe(true);
  await page.getByRole('radio',{name:new RegExp(delivery.label)}).check();
  const checkout = read('/api/v1/customer/checkout','POST');
  await page.getByRole('button',{name:'Pagar',exact:true}).click();
  const orderId = String((await (await checkout).json()).data.orderId);
  expect(orderId).toMatch(/^\d+$/);
  await expect(page).toHaveURL(new RegExp('/checkout/result/' + orderId + '$'));
  const historical = await page.request.get('/api/v1/customer/orders/' + orderId);
  expect(historical.status()).toBe(200);
  const snapshot = (await historical.json()).data;
  await page.goto('/customer/orders/' + orderId);
  expect(String(snapshot.id)).toBe(orderId);
  expect(CartCurrency.fromWire(snapshot.currency)).toBe(CartCurrency.Ars);
  expect([snapshot.subtotal,snapshot.shippingCost,snapshot.total].every(isArsAmount)).toBe(true);
  expect(Math.round(snapshot.total * 100)).toBe(Math.round(snapshot.subtotal * 100) + Math.round(snapshot.shippingCost * 100));
  expect(snapshot.lines[0]).toMatchObject({sku:second,quantity:2});
  const historicalLine = page.getByRole('table',{name:'Artículos de la orden'}).getByRole('row').filter({has:page.getByText('SKU ' + second,{exact:true})});
  await expect(historicalLine.getByRole('cell').nth(1)).toHaveText(String(snapshot.lines[0].quantity));
  await expect(historicalLine.getByRole('cell').nth(2)).toHaveText(money(snapshot.lines[0].effectiveUnitPrice,snapshot.currency));
  const facts = page.getByRole('region',{name:'Datos históricos de la orden'});
  for (const [name,amount] of [['Subtotal de productos',snapshot.subtotal],['Costo de envío',snapshot.shippingCost],['Total',snapshot.total]] as const) {
    await expect(facts.locator('dt').filter({hasText:new RegExp('^'+name+'$')}).locator('xpath=following-sibling::dd[1]')).toHaveText(money(amount,snapshot.currency));
  }
  await info.attach('correlacion-de-precios', {contentType:'application/json',body:JSON.stringify({
    sku, second, orderId, cardQuote, selectedQuote:chosen.price.price, cart:{currency:cart.currency,line,extended},
    snapshot:{currency:snapshot.currency,subtotal:snapshot.subtotal,shippingCost:snapshot.shippingCost,total:snapshot.total},
  })});
});
