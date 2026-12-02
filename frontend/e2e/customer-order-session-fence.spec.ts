import { expect, Locator, Page, Route, test } from '@playwright/test';
import { CustomerOrderReadAuthority, CustomerOrderReadPhase } from '../src/app/domain/order/customer-order-read-state';
import { OrderStatus, PaymentStatus, ShipmentStatus } from '../src/app/domain/order/commerce-states';
import { CartCurrency } from '../src/app/domain/cart/cart-currency';
import { formatCommercialAmount } from '../src/app/shared/commercial-amount';
import { CustomerOrderRefreshPhase } from '../src/app/features/orders/customer-order-refresh';
import { RouteActor } from '../src/app/features/navigation/productive-route-manifest';
import { installProductiveRouteFixture } from './support/productive-route-fixture';

const envelope = (data: unknown) => ({ code: 200, data, message: null, errorCode: null, retryable: null, traceId: null });
const actorA = { id: 'customer-a', orderId: 'ORDER-A-713', amount: 47913 };
const actorB = { id: 'customer-b', orderId: 'ORDER-B-892', amount: 36892 };
type Customer = typeof actorA;

function customerOrder(actor: Customer) {
  const unavailable = { state: 'UNAVAILABLE', value: null, reason: 'SOURCE_MISSING' };
  return {
    id: actor.orderId, orderNumber: actor.orderId, createdAt: '2026-11-08T10:00:00Z', updatedAt: '2026-11-08T10:00:00Z',
    orderStatus: OrderStatus.PendingPayment.wire, paymentStatus: PaymentStatus.Pending.wire, shipmentStatus: ShipmentStatus.Pending.wire,
    tracking: null, rmaStatus: 'NONE', fulfillmentEligibility: 'UNKNOWN', shipmentAction: null, rmaAction: null,
    currency: 'ARS', subtotal: actor.amount, shippingCost: 0, total: actor.amount,
    deliveryDecision: { state: 'LEGACY_MISSING_BLOCK', value: null },
    lines: [{ sku: actor.orderId, name: 'Producto ' + actor.id, quantity: 1, originalUnitPrice: actor.amount, effectiveUnitPrice: actor.amount, discountAmount: 0 }],
    buyerName: unavailable, buyerEmail: unavailable, payment: { state: 'KNOWN', value: PaymentStatus.Pending.wire, reason: null },
    delivery: { state: 'KNOWN', value: { recipient: null, street: 'Calle ' + actor.id, city: 'Ciudad', province: 'Provincia', postalCode: '1234', country: null }, reason: null },
    timeline: unavailable, returnEligibility: 'UNKNOWN',
  };
}

function heldRoute() {
  let hold!: (route: Route) => void;
  const received = new Promise<Route>(resolve => { hold = resolve; });
  return { hold, received };
}

const surfaces = [
  {
    view: 'sc-customer-orders-view',
    path: () => '/customer/orders',
    markers: (view: Locator, actor: Customer) => [
      view.getByRole('link', { name: 'Pedido ' + actor.orderId, exact: true }),
      view.getByText('Página 1 · 31 órdenes', { exact: true }),
    ],
  },
  {
    view: 'sc-customer-order-detail-view',
    path: (actor: Customer) => '/customer/orders/' + actor.orderId,
    markers: (view: Locator, actor: Customer) => [
      view.getByRole('heading', { name: 'Pedido ' + actor.orderId, exact: true }),
      view.getByText('Producto ' + actor.id, { exact: true }),
      view.getByText('Calle ' + actor.id, { exact: true }),
      view.locator('.sc-summary .sc-price').filter({ hasText: formatCommercialAmount(actor.amount, CartCurrency.Ars) }),
    ],
  },
  {
    view: 'sc-checkout-result-view',
    path: (actor: Customer) => '/checkout/result/' + actor.orderId,
    markers: (view: Locator, actor: Customer) => [
      view.getByText('Orden ' + actor.orderId, { exact: true }),
      view.locator('a[href="/customer/orders/' + actor.orderId + '"]'),
    ],
  },
];

async function assertNoFalseEmpty(view: Locator): Promise<void> {
  await expect(view.getByText(/Todavía no tenés pedidos|No encontramos este pedido en tu cuenta|Todavía no hay orden para mostrar/)).toHaveCount(0);
  await expect(view.getByRole('navigation', { name: 'Páginas de órdenes' })).toHaveCount(0);
}

async function installSession(page: Page, fixture: { actor: Customer | null }): Promise<void> {
  await installProductiveRouteFixture(page, RouteActor.Customer);
  await page.route('**/api/v1/customer/me', route => fixture.actor
    ? route.fulfill({ json: envelope({ id: fixture.actor.id, email: fixture.actor.id + '@example.test', firstName: 'Persona', lastName: 'Sintética' }) })
    : route.fulfill({ status: 401, json: { code: 401 } }));
}

test.use({ trace: 'on' });

for (const surface of surfaces) {
  test('clears private markers before logout completes on ' + surface.path(actorA), async ({ page }, info) => {
    const fixture: { actor: Customer | null } = { actor: actorA };
    await installSession(page, fixture);
    const logout = heldRoute();
    const refresh = heldRoute();
    const events: string[] = [];
    let reads = 0;
    let emptyList = false;
    const isResult = surface.view === 'sc-checkout-result-view';
    const isList = surface.view === 'sc-customer-orders-view';
    await page.route('**/api/v1/customer/auth/logout', route => {
      expect(route.request().method()).toBe('POST');
      events.push('logout POST held');
      logout.hold(route);
    });
    await page.route(/\/api\/v1\/customer\/orders(?:[/?]|$)/, route => {
      expect(route.request().method()).toBe('GET');
      const actor = fixture.actor;
      if (!actor) throw new Error('Order GET after logout');
      const path = new URL(route.request().url()).pathname;
      events.push('GET ' + path + ' for ' + actor.id);
      reads++;
      if (path.endsWith('/orders')) {
        return route.fulfill({ json: envelope({ items: emptyList ? [] : [customerOrder(actor)], page: 0, size: 25, total: emptyList ? 0 : 31, truncated: !emptyList }) });
      }
      expect(path).toBe('/api/v1/customer/orders/' + actor.orderId);
      if (isResult && reads === 2) return refresh.hold(route);
      return route.fulfill({ json: envelope(customerOrder(actor)) });
    });

    try {
      await page.goto(surface.path(actorA));
      const view = page.locator(surface.view);
      const markers = surface.markers(view, actorA);
      for (const marker of markers) await expect(marker).toBeVisible();
      if (isResult) {
        await view.getByRole('button', { name: 'Actualizar estado' }).click();
        await refresh.received;
        await expect(view.getByText(CustomerOrderRefreshPhase.Refreshing.label)).toBeVisible();
      }
      events.push('A visible');
      await page.getByRole('button', { name: 'Cerrar sesión' }).click();
      const logoutRoute = await logout.received;
      for (const marker of markers) await expect(marker).toHaveCount(0);
      await expect(view).toBeVisible();
      await expect(view.getByRole('status').filter({ hasText: CustomerOrderReadAuthority.Unknown.label })).toBeVisible();
      await expect(view).not.toContainText(actorA.orderId);
      await assertNoFalseEmpty(view);
      if (isResult) await expect(view.getByRole('heading', { name: 'Estado de compra', level: 1 })).toBeVisible();
      await expect(page).toHaveURL(surface.path(actorA));
      if (isResult) {
        await expect(view.getByText(CustomerOrderRefreshPhase.Refreshing.label)).toHaveCount(0);
        const late = await refresh.received;
        await late.fulfill({ json: envelope(customerOrder(actorA)) });
        const response = await late.request().response();
        if (response) await response.finished();
        events.push(response ? 'late refresh responded' : 'refresh cancelled');
        await expect(view).not.toContainText(actorA.orderId);
      }
      expect(reads).toBe(isResult ? 2 : 1);
      events.push('A cleared on mounted route before logout response');
      fixture.actor = null;
      await logoutRoute.fulfill({ json: envelope(null) });
      await expect(page).toHaveURL(/\/login(?:[?#]|$)/);

      fixture.actor = actorB;
      await page.goto(surface.path(actorB));
      for (const marker of surface.markers(view, actorB)) await expect(marker).toBeVisible();
      await expect(view).not.toContainText(actorA.orderId);
      expect(reads).toBe(isResult ? 3 : 2);
      events.push('B visible after authenticated session probe');
      if (isList) {
        emptyList = true;
        await page.reload();
        await expect(view.getByText('Todavía no tenés pedidos.', { exact: true })).toBeVisible();
        expect(reads).toBe(3);
      }
    } finally {
      await info.attach('controlled-network-events', { body: events.join('\n'), contentType: 'text/plain' });
    }
  });
}

for (const surface of surfaces) {
  test('admits an explicit keyboard read after the customer epoch changes on ' + surface.path(actorA), async ({ page }) => {
    await installSession(page, { actor: actorA });
    const secondRead = heldRoute();
    const isList = surface.view === 'sc-customer-orders-view';
    const isResult = surface.view === 'sc-checkout-result-view';
    let reads = 0;
    await page.route(/\/api\/v1\/customer\/orders(?:[/?]|$)/, route => {
      expect(route.request().method()).toBe('GET');
      if (++reads === 2) return secondRead.hold(route);
      return route.fulfill({ json: envelope(isList
        ? { items: [customerOrder(actorA)], page: 0, size: 25, total: 31, truncated: true }
        : customerOrder(actorA)) });
    });

    await page.goto(surface.path(actorA));
    const view = page.locator(surface.view);
    for (const marker of surface.markers(view, actorA)) await expect(marker).toBeVisible();
    // This development-harness hook simulates the epoch notification without navigating off the route.
    await page.evaluate(() => {
      const ng = (window as unknown as { ng: { getComponent(element: Element | null): { customer: { beginAuthenticationEpoch(): void } } } }).ng;
      ng.getComponent(document.querySelector('sc-shell')).customer.beginAuthenticationEpoch();
    });

    await expect(view.getByRole('status').filter({ hasText: CustomerOrderReadPhase.Idle.label })).toBeVisible();
    if (!isList) await expect(view.getByRole('heading', { level: 1, name: isResult ? 'Estado de compra' : 'Detalle del pedido' })).toBeVisible();
    await expect(view).not.toContainText(actorA.orderId);
    expect(reads).toBe(1);
    const pager = view.getByRole('navigation', { name: 'Páginas de órdenes' });
    if (isList) {
      await expect(pager).toBeVisible();
      await expect(pager).not.toContainText(/\d+ órdenes/);
    }
    const consult = view.getByRole('button', { name: isList ? 'Consultar pedidos' : 'Consultar pedido', exact: true });
    await consult.focus();
    await expect(consult).toBeFocused();
    await page.keyboard.press('Enter');
    const pending = await secondRead.received;
    if (isList) {
      const next = pager.getByRole('button', { name: 'Siguiente' });
      await expect(next).toHaveAttribute('aria-disabled', 'true');
      await expect(pager).not.toContainText(/\d+ órdenes/);
      await pending.fulfill({ status: 503, json: { code: 503, message: 'Consulta temporalmente indisponible' } });
      const retry = view.getByRole('button', { name: 'Reintentar' });
      await expect(retry).toBeVisible();
      await expect(next).toHaveAttribute('aria-disabled', 'true');
      await expect(pager).not.toContainText(/\d+ órdenes/);
      await retry.click();
    } else {
      await pending.fulfill({ json: envelope(customerOrder(actorA)) });
    }
    for (const marker of surface.markers(view, actorA)) await expect(marker).toBeVisible();
    expect(reads).toBe(isList ? 3 : 2);
  });
}
