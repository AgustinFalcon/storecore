import '@angular/compiler';
import { createEnvironmentInjector, EnvironmentInjector, runInInjectionContext } from '@angular/core';
import { firstValueFrom, NEVER, Observable, of, Subject, throwError } from 'rxjs';
import { AccessMutationFence } from '../../core/auth/access-mutation-fence';
import { UserCsrfRecovery } from '../../core/auth/user-csrf-recovery';
import { UserSession } from '../../core/auth/user-session';
import { AccessContext } from '../../domain/access/access-context';
import { DeliveryDecision } from '../../domain/cart/delivery';
import { CartCurrency } from '../../domain/cart/cart-currency';
import { FulfillmentEligibility, OrderStatus, PaymentStatus, RmaStatus, RmaTransition, ShipmentStatus, ShipmentTransition } from '../../domain/order/commerce-states';
import { AdminOrder } from '../../domain/order/order.entity';
import { firstOrderPage, OrderFactState } from '../../domain/order/order-projection';
import { AdvanceFulfillmentUseCase } from '../../domain/order/use-cases/advance-fulfillment.usecase';
import { GetAdminOrderUseCase } from '../../domain/order/use-cases/get-admin-order.usecase';
import { ListAdminOrdersUseCase } from '../../domain/order/use-cases/list-admin-orders.usecase';
import { FulfillmentOperation, FulfillmentTransportState } from './fulfillment-operation';
import { FulfillmentStore } from './fulfillment.store';

const unavailable = { state: OrderFactState.Unavailable, value: null, reason: null };
const approved = { state: OrderFactState.Known, value: PaymentStatus.Approved, reason: null };
function order(id: string, shipmentStatus = ShipmentStatus.Pending): AdminOrder {
  return { deliveryDecision: DeliveryDecision.fromWire({ state: 'LEGACY_MISSING_BLOCK', value: null }), orderNumber: null, createdAt: null, updatedAt: null,
    currency: CartCurrency.Unknown, subtotal: null, shippingCost: null, buyerName: unavailable, buyerEmail: unavailable, delivery: unavailable,
    payment: approved, timeline: unavailable, returnEligibility: { state: null } as unknown as AdminOrder['returnEligibility'],
    id, orderStatus: OrderStatus.Paid, paymentStatus: PaymentStatus.Approved, shipmentStatus, tracking: null, total: 100, lines: [],
    rmaStatus: RmaStatus.None, fulfillmentEligibility: FulfillmentEligibility.Eligible,
    shipmentAction: shipmentStatus === ShipmentStatus.Pending ? ShipmentTransition.Packed
      : shipmentStatus === ShipmentStatus.Preparing ? ShipmentTransition.Shipped : null,
    rmaAction: shipmentStatus === ShipmentStatus.Delivered ? RmaTransition.Received : null };
}
function page(...items: AdminOrder[]) { return { items, page: 0, size: 25, total: items.length, truncated: false }; }

function setup(overrides: {
  send?: (id: string) => Observable<AdminOrder>;
  read?: (id: string) => Observable<AdminOrder>;
  list?: () => Observable<ReturnType<typeof page>>;
  recover?: () => Observable<void>;
} = {}) {
  const injector = createEnvironmentInjector([], null as unknown as EnvironmentInjector);
  const a = order('A'), b = order('B');
  const send = vi.fn((id: string) => overrides.send?.(id) ?? of(a));
  const read = vi.fn((id: string) => overrides.read?.(id) ?? of(id === 'A' ? a : b));
  const list = vi.fn(() => overrides.list?.() ?? of(page(a, b)));
  const recover = vi.fn(() => overrides.recover?.() ?? of(undefined));
  const fence = new AccessMutationFence();
  const session = { csrf: vi.fn(() => 'csrf-1') } as unknown as UserSession;
  const store = runInInjectionContext(injector, () => new FulfillmentStore(
    { execute: list } as unknown as ListAdminOrdersUseCase,
    { execute: read } as unknown as GetAdminOrderUseCase,
    { ship: send, rma: send } as unknown as AdvanceFulfillmentUseCase,
    { recover } as unknown as UserCsrfRecovery, fence, session,
  ));
  store.load();
  return { store, send, read, list, recover, fence, injector, a, b, close: () => { store.ngOnDestroy(); injector.destroy(); } };
}

describe('FulfillmentStore per-order dispatch', () => {
  it('admits B while A is pending, sends FIFO, and never duplicates A', async () => {
    const aResponse = new Subject<AdminOrder>();
    const bResponse = new Subject<AdminOrder>();
    const t = setup({ send: (id) => id === 'A' ? aResponse : bResponse });
    try {
      t.store.ship({ orderId: 'A', status: ShipmentTransition.Packed, tracking: null });
      t.store.ship({ orderId: 'B', status: ShipmentTransition.Packed, tracking: null });
      t.store.ship({ orderId: 'A', status: ShipmentTransition.Packed, tracking: null });
      expect(t.send).toHaveBeenCalledTimes(1);
      expect((await firstValueFrom(t.store.operations$))['B']).toBe(FulfillmentOperation.Queued);
      aResponse.next(t.a);
      expect(t.send).toHaveBeenCalledTimes(2);
      expect(t.send.mock.calls.map((call) => call[0])).toEqual(['A', 'B']);
      bResponse.next(t.b);
    } finally { t.close(); }
  });

  it('keeps an admitted row frozen when a list GET sees its commit before the POST settles', async () => {
    const aResponse = new Subject<AdminOrder>();
    const bResponse = new Subject<AdminOrder>();
    const background = new Subject<ReturnType<typeof page>>();
    const bPreparing = order('B', ShipmentStatus.Preparing);
    const bCommitted = { ...bPreparing, shipmentStatus: ShipmentStatus.Shipped,
      shipmentAction: ShipmentTransition.Delivered, tracking: 'TRACK-B' };
    let lists = 0;
    const t = setup({
      list: () => ++lists === 1 ? of(page(order('A'), bPreparing)) : lists === 2 ? background : of(page(bCommitted)),
      send: (id) => id === 'A' ? aResponse : bResponse,
    });
    const visible = () => (t.store as unknown as { get(): { orders: readonly AdminOrder[] } }).get().orders;
    try {
      t.store.ship({ orderId: 'A', status: ShipmentTransition.Packed, tracking: null });
      t.store.setTracking({ orderId: 'B', value: 'TRACK-B' });
      t.store.ship({ orderId: 'B', status: ShipmentTransition.Shipped, tracking: 'TRACK-B' });
      aResponse.next(order('A', ShipmentStatus.Preparing));
      expect(t.send.mock.calls.map(([id]) => id)).toEqual(['A', 'B']);
      background.next(page(order('A', ShipmentStatus.Preparing), bCommitted));
      expect(visible().find((item) => item.id === 'B')?.shipmentAction).toBe(ShipmentTransition.Shipped);
      expect(visible().find((item) => item.id === 'B')?.shipmentStatus).toBe(ShipmentStatus.Preparing);
      expect((await firstValueFrom(t.store.operations$))['B']).toBe(FulfillmentOperation.Sending);
      expect((await firstValueFrom(t.store.drafts$))['B']).toBe('TRACK-B');
      t.store.changeQuery({ ...firstOrderPage, page: 1 });
      expect(visible().map((item) => item.id)).toEqual(['B']);
      expect(visible()[0].shipmentAction).toBe(ShipmentTransition.Shipped);
      bResponse.next(bCommitted);
      expect(visible()[0].shipmentAction).toBe(ShipmentTransition.Delivered);
    } finally { t.close(); }
  });

  it('keeps A blocked after an ambiguous failure, reads authority and never retries POST', async () => {
    const aResponse = new Subject<AdminOrder>();
    const aRead = new Subject<AdminOrder>();
    const retryRead = new Subject<AdminOrder>();
    let reads = 0;
    const t = setup({ send: () => aResponse, read: () => ++reads === 1 ? aRead : retryRead });
    try {
      t.store.ship({ orderId: 'A', status: ShipmentTransition.Packed, tracking: null });
      aResponse.error(new Error('lost response'));
      expect(t.read).toHaveBeenCalledTimes(1);
      expect((await firstValueFrom(t.store.operations$))['A']).toBe(FulfillmentOperation.Reading);
      t.store.ship({ orderId: 'A', status: ShipmentTransition.Packed, tracking: null });
      expect(t.send).toHaveBeenCalledTimes(1);
      aRead.error(new Error('offline'));
      expect((await firstValueFrom(t.store.operations$))['A']).toBe(FulfillmentOperation.ReadFailed);
      t.store.retryRead('A');
      expect(t.read).toHaveBeenCalledTimes(2);
      retryRead.next({ ...t.a, shipmentStatus: ShipmentStatus.Preparing, shipmentAction: ShipmentTransition.Shipped });
      expect((await firstValueFrom(t.store.operations$))['A']).toBe(FulfillmentOperation.Applied);
      expect(t.send).toHaveBeenCalledTimes(1);
    } finally { t.close(); }
  });

  it('rejects direct cross ship/RMA commands for one order', () => {
    const response = new Subject<AdminOrder>();
    const t = setup({ send: () => response });
    try {
      t.store.ship({ orderId: 'A', status: ShipmentTransition.Packed, tracking: null });
      t.store.rma({ orderId: 'A', status: RmaTransition.Received });
      expect(t.send).toHaveBeenCalledTimes(1);
      t.store.ship({ orderId: 'B', status: ShipmentTransition.Delivered, tracking: null });
      expect(t.send).toHaveBeenCalledTimes(1);
    } finally { t.close(); }
  });

  it('purges queued work when USER generation changes', () => {
    const t = setup({ send: () => NEVER });
    try {
      t.store.ship({ orderId: 'A', status: ShipmentTransition.Packed, tracking: null });
      t.store.ship({ orderId: 'B', status: ShipmentTransition.Packed, tracking: null });
      t.fence.advance(AccessContext.User);
      expect((t.store as unknown as { get(): { orders: AdminOrder[] } }).get().orders).toEqual([]);
      expect(t.send).toHaveBeenCalledTimes(1);
    } finally { t.close(); }
  });

  it('blocks unknown and stale commands before transport', () => {
    const t = setup();
    try {
      t.store.ship({ orderId: 'missing', status: ShipmentTransition.Packed, tracking: null });
      t.store.ship({ orderId: 'A', status: ShipmentTransition.Delivered, tracking: null });
      expect(t.send).not.toHaveBeenCalled();
    } finally { t.close(); }
  });

  it('starts the POST deadline only when dequeued and limits reconciliation to 15 seconds', async () => {
    vi.useFakeTimers();
    let reads = 0;
    const t = setup({ send: () => NEVER, read: () => { ++reads; return NEVER; } });
    try {
      t.store.ship({ orderId: 'A', status: ShipmentTransition.Packed, tracking: null });
      t.store.ship({ orderId: 'B', status: ShipmentTransition.Packed, tracking: null });
      expect(t.send).toHaveBeenCalledTimes(1);
      await vi.advanceTimersByTimeAsync(29_999);
      expect(reads).toBe(0);
      await vi.advanceTimersByTimeAsync(1);
      expect(reads).toBe(1);
      expect((await firstValueFrom(t.store.operations$))['A']).toBe(FulfillmentOperation.Reading);
      await vi.advanceTimersByTimeAsync(14_999);
      expect((await firstValueFrom(t.store.operations$))['A']).toBe(FulfillmentOperation.Reading);
      await vi.advanceTimersByTimeAsync(1);
      expect((await firstValueFrom(t.store.operations$))['A']).toBe(FulfillmentOperation.ReadFailed);
      expect(t.send.mock.calls.filter((call) => call[0] === 'A')).toHaveLength(1);
      t.store.retryRead('A');
      expect(reads).toBe(2);
    } finally { t.close(); vi.useRealTimers(); }
  });

  it('discards an old page response and does not insert a reconciled order into another page', async () => {
    const oldPage = new Subject<ReturnType<typeof page>>();
    const currentPage = new Subject<ReturnType<typeof page>>();
    const aResponse = new Subject<AdminOrder>();
    let lists = 0;
    const t = setup({ list: () => ++lists === 1 ? of(page(order('A'), order('B'))) : lists === 2 ? oldPage : currentPage,
      send: () => aResponse });
    try {
      t.store.ship({ orderId: 'A', status: ShipmentTransition.Packed, tracking: null });
      t.store.load();
      aResponse.next({ ...t.a, shipmentStatus: ShipmentStatus.Preparing, shipmentAction: ShipmentTransition.Shipped });
      oldPage.next(page(t.a, t.b));
      currentPage.next(page(t.b));
      expect((await firstValueFrom(t.store.orders$)).map((item) => item.id)).toEqual(['B']);
      expect(t.list).toHaveBeenCalledTimes(3);
    } finally { t.close(); }
  });

  it('holds B after a failed CSRF probe and resumes without replaying A', () => {
    const aResponse = new Subject<AdminOrder>();
    const bResponse = new Subject<AdminOrder>();
    const failedProbe = new Subject<void>();
    let probes = 0;
    const t = setup({ send: (id) => id === 'A' ? aResponse : bResponse,
      read: () => NEVER,
      recover: () => ++probes === 1 ? failedProbe : of(undefined) });
    try {
      t.store.ship({ orderId: 'A', status: ShipmentTransition.Packed, tracking: null });
      t.store.ship({ orderId: 'B', status: ShipmentTransition.Packed, tracking: null });
      aResponse.error(new Error('lost response'));
      expect(t.send).toHaveBeenCalledTimes(1);
      failedProbe.error(new Error('offline'));
      expect(t.send).toHaveBeenCalledTimes(1);
      expect((t.store as unknown as { get(): { transportState: FulfillmentTransportState } }).get().transportState).toBe(FulfillmentTransportState.Failed);
      t.store.resume();
      expect(probes).toBe(2);
      expect((t.store as unknown as { get(): { transportState: FulfillmentTransportState } }).get().transportState).toBe(FulfillmentTransportState.Ready);
      expect(t.send.mock.calls.map((call) => call[0])).toEqual(['A', 'B']);
      expect((t.store as unknown as { get(): { operations: Record<string, FulfillmentOperation> } }).get().operations['A']).toBe(FulfillmentOperation.Reading);
    } finally { t.close(); }
  });

  it('reports renewal progress and ignores repeated resume while the probe is pending', async () => {
    const failedProbe = new Subject<void>();
    const resumeProbe = new Subject<void>();
    let probes = 0;
    const t = setup({ send: () => throwError(() => new Error('lost response')),
      read: () => NEVER,
      recover: () => ++probes === 1 ? failedProbe : resumeProbe });
    try {
      t.store.ship({ orderId: 'A', status: ShipmentTransition.Packed, tracking: null });
      failedProbe.error(new Error('offline'));
      expect(await firstValueFrom(t.store.transportState$)).toBe(FulfillmentTransportState.Failed);
      t.store.resume();
      expect(await firstValueFrom(t.store.transportState$)).toBe(FulfillmentTransportState.Renewing);
      expect((await firstValueFrom(t.store.transportState$)).label).toBe('Renovando la sesión…');
      t.store.resume();
      expect(probes).toBe(2);
      resumeProbe.next();
      expect(await firstValueFrom(t.store.transportState$)).toBe(FulfillmentTransportState.Ready);
    } finally { t.close(); }
  });

  it('keeps an admitted tracking draft across pagination and clears it after confirmed advancement off-page', async () => {
    const preparing = order('A', ShipmentStatus.Preparing), b = order('B');
    const response = new Subject<AdminOrder>();
    let lists = 0;
    const t = setup({ list: () => of(++lists === 2 ? page(b) : page(preparing, b)), send: () => response });
    try {
      t.store.setTracking({ orderId: 'A', value: 'TRACK-A' });
      t.store.ship({ orderId: 'A', status: ShipmentTransition.Shipped, tracking: 'TRACK-A' });
      t.store.changeQuery({ ...firstOrderPage, page: 1 });
      expect((await firstValueFrom(t.store.drafts$))['A']).toBe('TRACK-A');
      expect((await firstValueFrom(t.store.orders$)).map((item) => item.id)).toEqual(['B']);
      response.next({ ...preparing, shipmentStatus: ShipmentStatus.Shipped, shipmentAction: ShipmentTransition.Delivered });
      expect(await firstValueFrom(t.store.drafts$)).toEqual({});
      t.store.changeQuery(firstOrderPage);
      expect((await firstValueFrom(t.store.drafts$))['A']).toBeUndefined();
    } finally { t.close(); }
  });

  it('preserves tracking if authoritative GET still permits the same transition', async () => {
    const preparing = order('A', ShipmentStatus.Preparing);
    const t = setup({ list: () => of(page(preparing)),
      send: () => throwError(() => new Error('lost response')),
      read: () => of(preparing) });
    try {
      t.store.setTracking({ orderId: 'A', value: 'TRACK-A' });
      t.store.ship({ orderId: 'A', status: ShipmentTransition.Shipped, tracking: 'TRACK-A' });
      expect((await firstValueFrom(t.store.drafts$))['A']).toBe('TRACK-A');
      expect((await firstValueFrom(t.store.operations$))['A']).toBe(FulfillmentOperation.NotApplied);
    } finally { t.close(); }
  });

  it('clears drafts on USER generation change', async () => {
    const preparing = order('A', ShipmentStatus.Preparing);
    const t = setup({ list: () => of(page(preparing)) });
    try {
      t.store.setTracking({ orderId: 'A', value: 'TRACK-A' });
      expect((await firstValueFrom(t.store.drafts$))['A']).toBe('TRACK-A');
      t.fence.advance(AccessContext.User);
      expect(await firstValueFrom(t.store.drafts$)).toEqual({});
    } finally { t.close(); }
  });

  it('removes stale rows on an operator page change, including a failed read, without releasing A', async () => {
    const pageRead = new Subject<ReturnType<typeof page>>();
    const aResponse = new Subject<AdminOrder>();
    const bResponse = new Subject<AdminOrder>();
    let lists = 0;
    const t = setup({ list: () => ++lists === 1 ? of(page(order('A'), order('B'))) : pageRead,
      send: (id) => id === 'A' ? aResponse : bResponse });
    try {
      t.store.ship({ orderId: 'A', status: ShipmentTransition.Packed, tracking: null });
      t.store.changeQuery({ ...firstOrderPage, page: 1 });
      expect(await firstValueFrom(t.store.orders$)).toEqual([]);
      t.store.ship({ orderId: 'B', status: ShipmentTransition.Packed, tracking: null });
      pageRead.error(new Error('offline'));
      t.store.ship({ orderId: 'B', status: ShipmentTransition.Packed, tracking: null });
      aResponse.next({ ...t.a, shipmentStatus: ShipmentStatus.Preparing, shipmentAction: ShipmentTransition.Shipped });
      expect(t.send.mock.calls.map(([id]) => id)).toEqual(['A']);
      expect(await firstValueFrom(t.store.orders$)).toEqual([]);
    } finally { t.close(); }
  });

  it('keeps current-page rows mounted during a background refresh', async () => {
    const background = new Subject<ReturnType<typeof page>>();
    let lists = 0;
    const t = setup({ list: () => ++lists === 1 ? of(page(order('A'), order('B'))) : background });
    try {
      t.store.load();
      expect((await firstValueFrom(t.store.orders$)).map((item) => item.id)).toEqual(['A', 'B']);
      background.next(page(t.b));
      expect((await firstValueFrom(t.store.orders$)).map((item) => item.id)).toEqual(['B']);
    } finally { t.close(); }
  });

  it('shows an explicit unapplied outcome after a fast authoritative GET for shipment and RMA', async () => {
    for (const [snapshot, sendCommand] of [
      [order('A'), (store: FulfillmentStore) => store.ship({ orderId: 'A', status: ShipmentTransition.Packed, tracking: null })],
      [order('A', ShipmentStatus.Delivered), (store: FulfillmentStore) => store.rma({ orderId: 'A', status: RmaTransition.Received })],
    ] as const) {
      const t = setup({ list: () => of(page(snapshot)),
        send: () => throwError(() => new Error('lost response')),
        read: () => of(snapshot) });
      try {
        sendCommand(t.store);
        expect((await firstValueFrom(t.store.operations$))['A'].label).toBe('Sin aplicar; podés volver a intentar');
        expect((await firstValueFrom(t.store.operations$))['A'].maySend).toBe(true);
        sendCommand(t.store);
        expect(t.send).toHaveBeenCalledTimes(2);
      } finally { t.close(); }
    }
  });
});
