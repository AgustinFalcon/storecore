import { randomUUID } from 'node:crypto';
import { expect, test, type APIRequestContext, type APIResponse, type Page, type Request } from '@playwright/test';
import { DeliveryMode, DeliveryQuote } from '../src/app/domain/cart/delivery';
import { LoyaltyOutcome, LoyaltyReceipt, ReservationState } from '../src/app/domain/loyalty/customer-loyalty';
import { CheckoutAttemptState } from '../src/app/domain/cart/checkout-attempt-state';
import { RouteEvidenceMode } from '../src/app/features/navigation/route-evidence';
import { RealmFixture, database, origin, password, uiLogin } from './support/fixtures';

enum FixtureModule { Storefront = 'STOREFRONT', Catalog = 'CATALOG', Payments = 'PAYMENTS_MP', Fulfillment = 'MANUAL_FULFILLMENT', Loyalty = 'LOYALTY' }
enum FixtureCapabilityState { Active = 'ACTIVE', Disabled = 'DISABLED' }
enum FixtureClassification { Standard = 'STANDARD' }
enum FixtureEvidence { Accountant = 'MERCHANT_ACCOUNTANT_PROFILE' }
const admin = 'cfe-user-admin@example.test';
const quotePath = '/api/v1/customer/loyalty/reservations';
const checkoutPath = '/api/v1/customer/checkout';
const loyaltyJournal = 'sc:customer-loyalty-attempt:v1';
const checkoutJournal = 'sc:customer-checkout-attempt:v1';
const epochKey = 'sc:customer-auth-epoch:v1';
let originalLoyaltyState: FixtureCapabilityState;
let productSku = '';

function path(request: Request): string { return new URL(request.url()).pathname; }
function isPost(request: Request, expected: string): boolean { return request.method() === 'POST' && path(request) === expected; }
function configure(module: FixtureModule, state: FixtureCapabilityState): void {
  database(`SELECT capability_session_change_configuration(u.id,s.id,'${module}',m.config_version,'${state}',m.config,'${randomUUID()}'::uuid,'PCC D3 browser fixture')
    FROM users u JOIN identity_sessions s ON s.user_id=u.id AND s.subject_kind='USER' AND s.revoked_at IS NULL
    CROSS JOIN module_configurations m WHERE u.email='${admin}' AND m.module_code='${module}' AND m.state<>'${state}'
    ORDER BY s.issued_at DESC LIMIT 1;`);
  expect(database(`SELECT state FROM module_configurations WHERE module_code='${module}';`)).toBe(state);
}
async function mutate(client: APIRequestContext, realm: RealmFixture, route: string, data: unknown, key?: string, method: 'POST' | 'PUT' = 'POST'): Promise<APIResponse> {
  const csrf = await client.get(`/api/v1/${realm.path}/auth/csrf`);
  expect(csrf.status()).toBe(200);
  return client.fetch(route, { method, headers: { Origin: origin, 'X-CSRF-Token': csrf.headers()['x-csrf-token']!, ...(key ? { 'Idempotency-Key': key } : {}) }, data });
}
interface Fixture { readonly email: string; readonly customer: string; readonly wallet: string; readonly pickup: DeliveryQuote; }
async function fixture(page: Page): Promise<Fixture> {
  const email = `ld3-${randomUUID()}@example.test`;
  expect((await page.request.post('/api/v1/customer/auth/register', { headers: { Origin: origin }, data: { email, password, firstName: 'Loyalty', lastName: 'Fixture' } })).status()).toBe(201);
  const customer = database(`SELECT id FROM customers WHERE email='${email}';`);
  database(`DO $$ DECLARE wallet BIGINT; source UUID:=gen_random_uuid(); ledger BIGINT; lot BIGINT; accepted TIMESTAMPTZ:=date_trunc('second',clock_timestamp()); BEGIN
    INSERT INTO loyalty_wallets(customer_id) VALUES (${customer}) RETURNING id INTO wallet;
    INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at)
      VALUES(source,wallet,'ADMIN_ADJUSTMENT','browser-'||source,'loyalty-policy-v1',1000,accepted);
    INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,direction,points,recorded_at)
      VALUES(wallet,source,'MANUAL_ADJUSTMENT','CREDIT',1000,accepted) RETURNING id INTO ledger;
    INSERT INTO loyalty_lots(wallet_id,ledger_id,issued,accepted_at,expires_at)
      VALUES(wallet,ledger,1000,accepted,accepted+interval '365 days') RETURNING id INTO lot;
    INSERT INTO loyalty_lot_partitions(lot_id,wallet_id,issued,free,held,redeemed,expired,reversed) VALUES(lot,wallet,1000,1000,0,0,0,0);
    INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES(gen_random_uuid(),wallet,lot,ledger,'ISSUE',1000,accepted);
    END $$;`);
  const wallet = database(`SELECT id FROM loyalty_wallets WHERE customer_id=${customer};`);
  expect(wallet).toMatch(/^[1-9][0-9]*$/);
  expect((await mutate(page.request, RealmFixture.Customer, '/api/v1/customer/cart/items', { sku: productSku, quantity: 2 }, undefined, 'PUT')).status()).toBe(200);
  const cart = (await (await page.request.get('/api/v1/customer/cart')).json()).data;
  const pickup = DeliveryQuote.listFromWire(cart.deliveryOptions).find(option => option.mode === DeliveryMode.Pickup);
  if (!pickup?.known) throw new Error('Missing real pickup fixture policy');
  await page.goto('/checkout');
  await page.getByRole('radio', { name: new RegExp(pickup.label) }).check();
  return { email, customer, wallet, pickup };
}
async function quote(page: Page, points = '1'): Promise<{ receipt: LoyaltyReceipt; request: Request }> {
  await page.getByLabel('Puntos a reservar').fill(points);
  const result = page.waitForResponse(response => isPost(response.request(), quotePath));
  await page.getByRole('button', { name: 'Cotizar puntos', exact: true }).click();
  const response = await result;
  const receipt = LoyaltyReceipt.fromWire(await response.json());
  expect(receipt.known).toBe(true);
  return { receipt, request: response.request() };
}

test.beforeAll(() => {
  const raw = database("SELECT state FROM module_configurations WHERE module_code='LOYALTY';");
  if (raw !== FixtureCapabilityState.Disabled && raw !== FixtureCapabilityState.Active) throw new Error('Unexpected initial loyalty fixture configuration');
  originalLoyaltyState = raw;
  for (const module of Object.values(FixtureModule)) configure(module, FixtureCapabilityState.Active);
  productSku = `LD3-${randomUUID()}`;
  const variant = database(`WITH product AS (
      INSERT INTO products(name,slug,status,base_price,description)
      VALUES('PCC D3 loyalty fixture','${randomUUID()}','ACTIVE',100,'Real loyalty browser fixture') RETURNING id),
    variant AS (
      INSERT INTO product_variants(product_id,sku,label)
      SELECT id,'${productSku}','PCC D3 loyalty fixture' FROM product RETURNING id)
    SELECT id FROM variant;`);
  expect(variant).toMatch(/^[1-9][0-9]*$/);
  database(`INSERT INTO inventory_balances(variant_id,available_quantity,safety_stock) VALUES (${variant},80,0) ON CONFLICT(variant_id) DO UPDATE SET available_quantity=80,safety_stock=0;`);
  database(`INSERT INTO catalog_loyalty_price_profiles(variant_id,revision,currency,gross_unit_minor,merchandise_unit_minor,excluded_tax_unit_minor,classification,evidence_kind,source_reference,admin_command_id,recorded_at)
    VALUES(${variant},1,'ARS',10000,8000,2000,'${FixtureClassification.Standard}','${FixtureEvidence.Accountant}','pcc-d3-browser-accountant','${randomUUID()}',date_trunc('second',clock_timestamp()));`);
});
test.beforeEach(({}, info) => info.annotations.push({ type: 'evidence', description: RouteEvidenceMode.RealBackendLocalProvider.wire }));
test.afterAll(() => configure(FixtureModule.Loyalty, originalLoyaltyState));

test('D3 real quote selection binds exactly one checkout and preserves gross/net evidence under duplicate submit', async ({ page }) => {
  const seeded = await fixture(page);
  const result = await quote(page);
  expect(result.receipt.outcome).toBe(LoyaltyOutcome.Applied);
  expect(result.receipt.reservation?.state).toBe(ReservationState.Quoted);
  await page.getByRole('button', { name: 'Usar esta reserva', exact: true }).click();
  let count = 0;
  let release!: () => void;
  const held = new Promise<void>(resolve => { release = resolve; });
  let committed!: () => void;
  const didCommit = new Promise<void>(resolve => { committed = resolve; });
  let order = '', command: Record<string, unknown> = {};
  await page.route(`**${checkoutPath}`, async route => {
    count++; command = route.request().postDataJSON();
    const response = await route.fetch(); expect(response.status()).toBe(200);
    order = String((await response.json()).data.orderId); committed(); await held; await route.fulfill({ response });
  });
  await page.getByRole('button', { name: 'Pagar', exact: true }).click();
  await didCommit;
  await expect(page.getByRole('button', { name: 'Pagar', exact: true })).toHaveCount(0);
  await page.locator('sc-checkout-page-view form').dispatchEvent('submit');
  expect(count).toBe(1);
  release();
  await expect(page).toHaveURL(new RegExp(`/checkout/result/${order}$`));
  expect(command).toMatchObject({ addressId: null, addressRevision: null, loyaltyReservation: result.receipt.reservation?.selection.toWire() });
  expect(database(`SELECT count(*) FROM orders o JOIN payments p ON p.order_id=o.id JOIN checkout_idempotency_claims c ON c.id=o.checkout_claim_id JOIN loyalty_checkout_bindings b ON b.order_id=o.id WHERE o.id=${order} AND o.customer_id=${seeded.customer} AND o.subtotal=199.00 AND p.amount=199.00;`)).toBe('1');
  expect(database(`SELECT sum(subtotal) FROM order_items WHERE order_id=${order};`)).toBe('200.00');
  expect(database(`SELECT count(*) FROM loyalty_checkout_bindings WHERE reservation_id='${result.receipt.reservation!.id}';`)).toBe('1');
});

test('D3 explicit null pickup survives lost checkout response and reload with exact manual replay', async ({ page }) => {
  await fixture(page);
  const commands: unknown[] = [];
  let order = '';
  await page.route(`**${checkoutPath}`, async route => {
    commands.push(route.request().postDataJSON()); const response = await route.fetch(); expect(response.status()).toBe(200);
    order = String((await response.json()).data.orderId);
    if (commands.length === 1) await route.abort('failed'); else await route.fulfill({ response });
  });
  await page.getByRole('button', { name: 'Pagar', exact: true }).click();
  await expect(page.getByRole('button', { name: CheckoutAttemptState.Retryable.label, exact: true })).toBeEnabled();
  expect(commands[0]).toMatchObject({ loyaltyReservation: null, addressId: null, addressRevision: null });
  await page.reload();
  await expect(page.getByRole('button', { name: CheckoutAttemptState.Retryable.label, exact: true })).toBeEnabled();
  expect(commands).toHaveLength(1);
  await page.getByRole('button', { name: CheckoutAttemptState.Retryable.label, exact: true }).click();
  await expect(page).toHaveURL(new RegExp(`/checkout/result/${order}$`));
  expect(commands).toHaveLength(2); expect(commands[1]).toEqual(commands[0]);
  expect(database(`SELECT count(*) FROM orders o JOIN payments p ON p.order_id=o.id JOIN checkout_idempotency_claims c ON c.id=o.checkout_claim_id WHERE o.id=${order};`)).toBe('1');
  expect(database(`SELECT count(*) FROM loyalty_checkout_bindings WHERE order_id=${order};`)).toBe('0');
});

test('D3 stale loyalty selection becomes a correctable checkout conflict without retaining the payment command', async ({ page }) => {
  const seeded = await fixture(page);
  const result = await quote(page);
  const reservation = result.receipt.reservation;
  expect(reservation?.state).toBe(ReservationState.Quoted);
  await page.getByRole('button', { name: 'Usar esta reserva', exact: true }).click();
  const cancelled = database(`SELECT public.loyalty_customer_cancel_reservation(${seeded.customer},s.id,'${randomUUID()}',
      '${reservation!.id}',${reservation!.revision},'${'a'.repeat(64)}')::text
    FROM identity_sessions s WHERE s.subject_kind='CUSTOMER' AND s.customer_id=${seeded.customer}
      AND s.revoked_at IS NULL ORDER BY s.issued_at DESC LIMIT 1;`);
  expect(JSON.parse(cancelled).outcome).toBe(LoyaltyOutcome.Applied.wire);
  const rejected = page.waitForResponse(response => isPost(response.request(), checkoutPath));
  await page.getByRole('button', { name: 'Pagar', exact: true }).click();
  const response = await rejected;
  expect(response.status()).toBe(409);
  expect((await response.json()).errorCode).toBe('CHECKOUT_CONTEXT_CHANGED');
  await expect(page.getByRole('button', { name: 'Cancelar reserva', exact: true })).toBeEnabled();
  expect(await page.evaluate(key => sessionStorage.getItem(key), checkoutJournal)).toBeNull();
  const reconciled = page.waitForResponse(candidate => isPost(candidate.request(), `/api/v1/customer/loyalty/reservations/${reservation!.id}/commands`));
  await page.getByRole('button', { name: 'Cancelar reserva', exact: true }).click();
  const reconciliation = await reconciled;
  expect(reconciliation.status()).toBe(409);
  expect(LoyaltyReceipt.fromWire(await reconciliation.json()).outcome).toBe(LoyaltyOutcome.InvalidState);
  await expect(page.getByText(ReservationState.Released.label, { exact: false })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Cancelar reserva', exact: true })).toHaveCount(0);
  await page.getByRole('radio', { name: new RegExp(seeded.pickup.label) }).check();
  const completed = page.waitForResponse(candidate => isPost(candidate.request(), checkoutPath));
  await page.getByRole('button', { name: 'Pagar', exact: true }).click();
  expect((await completed).status()).toBe(200);
});

test('D3 lost quote recovers its private receipt on reload without issuing a second reservation', async ({ page }) => {
  const seeded = await fixture(page); let posts = 0, key = '';
  await page.route(`**${quotePath}`, async route => {
    if (route.request().method() !== 'POST') return route.continue();
    posts++; key = route.request().headers()['idempotency-key'];
    const response = await route.fetch(); expect(response.status()).toBe(200); await route.abort('failed');
  });
  await page.getByLabel('Puntos a reservar').fill('1');
  await page.getByRole('button', { name: 'Cotizar puntos', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Consultar comprobante privado', exact: true })).toBeVisible();
  const recovery = page.waitForResponse(response => path(response.request()) === `/api/v1/customer/loyalty/commands/${key}`);
  await page.reload(); expect((await recovery).status()).toBe(200);
  await expect(page.getByRole('button', { name: 'Usar esta reserva', exact: true })).toBeVisible();
  expect(posts).toBe(1);
  expect(database(`SELECT count(*) FROM loyalty_reservations WHERE wallet_id=${seeded.wallet};`)).toBe('1');
  expect(await page.evaluate(key => sessionStorage.getItem(key), loyaltyJournal)).toBeNull();
});

test('D3 a late real wallet response after logout cannot start a reservation or restore the old context', async ({ page }) => {
  const seeded = await fixture(page);
  // The informational checkout wallet has its own GET. Wait for it to settle so
  // this interception holds the quote's wallet read, not the display snapshot.
  await expect(page.getByRole('region', { name: 'Tu saldo de puntos' })).toContainText('Disponibles');
  let release!: () => void, observed!: () => void;
  const held = new Promise<void>(resolve => { release = resolve; });
  const received = new Promise<void>(resolve => { observed = resolve; });
  let posts = 0;
  let intercepted = false;
  page.on('request', request => { if (isPost(request, quotePath)) posts++; });
  await page.route('**/api/v1/customer/loyalty', async route => {
    if (intercepted) return route.continue();
    intercepted = true;
    const response = await route.fetch(); expect(response.status()).toBe(200); observed(); await held;
    await route.fulfill({ response }).catch(() => { /* Logout cancelled the obsolete browser request. */ });
  });
  await page.getByLabel('Puntos a reservar').fill('1');
  await page.getByRole('button', { name: 'Cotizar puntos', exact: true }).click();
  await received;
  const logout = page.waitForResponse(response => path(response.request()) === '/api/v1/customer/auth/logout');
  await page.getByRole('button', { name: 'Cerrar sesión', exact: true }).click();
  expect((await logout).status()).toBe(204);
  release();
  await page.goto('/checkout');
  await expect(page.getByRole('button', { name: 'Cotizar puntos', exact: true })).toHaveCount(0);
  expect(posts).toBe(0);
  expect(database(`SELECT count(*) FROM loyalty_reservations WHERE wallet_id=${seeded.wallet};`)).toBe('0');
  expect(await page.evaluate(key => sessionStorage.getItem(key), loyaltyJournal)).toBeNull();
});

test('D3 durable rejection is recovered and foreign receipt is privacy equivalent to missing', async ({ page, browser }) => {
  await fixture(page);
  const rejected = await quote(page, '1001');
  expect(rejected.receipt.outcome).toBe(LoyaltyOutcome.InvalidDefinition);
  await expect(page.getByText('La solicitud fue rechazada. El comprobante quedó recuperado.', { exact: true })).toBeVisible();
  const key = rejected.request.headers()['idempotency-key'];
  const own = await page.request.get(`/api/v1/customer/loyalty/commands/${key}`);
  expect(own.status()).toBe(200); expect(LoyaltyReceipt.fromWire(await own.json()).outcome).toBe(LoyaltyOutcome.InvalidDefinition);
  const replay = await mutate(page.request, RealmFixture.Customer, quotePath, rejected.request.postDataJSON(), key);
  expect(replay.status()).toBe(409); expect(await replay.json()).toEqual(await own.json());
  const other = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: true });
  try {
    const stranger = await other.newPage();
    expect((await stranger.request.post('/api/v1/customer/auth/register', { headers: { Origin: origin }, data: { email: `foreign-${randomUUID()}@example.test`, password, firstName: 'Foreign', lastName: 'Fixture' } })).status()).toBe(201);
    const foreign = await stranger.request.get(`/api/v1/customer/loyalty/commands/${key}`);
    const missing = await stranger.request.get(`/api/v1/customer/loyalty/commands/${randomUUID()}`);
    expect(foreign.status()).toBe(404); expect(missing.status()).toBe(404);
    expect(await foreign.json()).toEqual(await missing.json());
    expect(foreign.headers()['cache-control']).toBe('no-store'); expect(missing.headers()['cache-control']).toBe('no-store');
  } finally { await other.close(); }
});

for (const samePrincipal of [true, false]) {
  test(`D3 authentication generation invalidates uncertain intent after ${samePrincipal ? 'same principal reauthentication' : 'principal replacement'}`, async ({ page, context }) => {
    const seeded = await fixture(page);
    await page.route(`**${quotePath}`, async route => {
      if (route.request().method() !== 'POST') return route.continue();
      const response = await route.fetch(); expect(response.status()).toBe(200); await route.abort('failed');
    });
    await page.getByLabel('Puntos a reservar').fill('1');
    await page.getByRole('button', { name: 'Cotizar puntos', exact: true }).click();
    await expect(page.getByRole('button', { name: 'Consultar comprobante privado', exact: true })).toBeVisible();
    const oldEpoch = await page.evaluate(key => sessionStorage.getItem(key), epochKey);
    await context.clearCookies();
    if (!samePrincipal) {
      expect((await page.request.post('/api/v1/customer/auth/register', { headers: { Origin: origin }, data: { email: `replacement-${randomUUID()}@example.test`, password, firstName: 'Replacement', lastName: 'Fixture' } })).status()).toBe(201);
      await context.clearCookies();
    }
    const email = samePrincipal ? seeded.email : database("SELECT email FROM customers WHERE email LIKE 'replacement-%@example.test' ORDER BY id DESC LIMIT 1;");
    await uiLogin(page, email);
    await page.goto('/checkout');
    await expect.poll(() => page.evaluate(key => sessionStorage.getItem(key), epochKey)).not.toBe(oldEpoch);
    expect(await page.evaluate(key => sessionStorage.getItem(key), loyaltyJournal)).toBeNull();
    expect(await page.evaluate(key => sessionStorage.getItem(key), checkoutJournal)).toBeNull();
    await expect(page.getByRole('button', { name: 'Usar esta reserva', exact: true })).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Consultar comprobante privado', exact: true })).toHaveCount(0);
  });
}
