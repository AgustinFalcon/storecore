import { BehaviorSubject, Subject } from 'rxjs';
import { AccessCoordinator } from '../../core/auth/access-coordinator';
import { AccessMutationFence } from '../../core/auth/access-mutation-fence';
import { CustomerSession } from '../../core/auth/customer-session';
import { AccessContext } from '../../domain/access/access-context';
import { AccessState, SessionProbe } from '../../domain/access/session-probe';
import { mapCustomerOrder } from '../../data/mappers/http-mappers';
import { CustomerOrder } from '../../domain/order/order.entity';
import { OrderStatus, PaymentStatus, ShipmentStatus } from '../../domain/order/commerce-states';
import { GetMyOrderUseCase } from '../../domain/order/use-cases/get-my-order.usecase';
import { CustomerOrderDetailStore } from './customer-order-detail.store';
import { CustomerOrderRefreshPhase } from './customer-order-refresh';

function authorizedStore(execute: ReturnType<typeof vi.fn>): CustomerOrderDetailStore {
  const fence = new AccessMutationFence();
  const customer = new CustomerSession(fence);
  const principal = { id: 'customer-test', email: 'customer@example.test', firstName: 'Test', lastName: 'Customer', phone: '' };
  customer.commit(principal, 'csrf-test');
  const state = AccessState.resolve(SessionProbe.authenticated(principal, 'csrf-test'), SessionProbe.Anonymous, AccessContext.Customer);
  const access = { state: () => state, stateChanges$: new BehaviorSubject(state) } as unknown as AccessCoordinator;
  return new CustomerOrderDetailStore({ execute } as unknown as GetMyOrderUseCase, customer, access, fence);
}

function order(id: string, paymentStatus: PaymentStatus): CustomerOrder {
  return {
    ...mapCustomerOrder({}), id, paymentStatus,
    orderStatus: paymentStatus === PaymentStatus.Approved ? OrderStatus.Paid : OrderStatus.PendingPayment,
    shipmentStatus: ShipmentStatus.Pending, tracking: null, total: 0, lines: [],
  };
}

describe('CustomerOrderDetailStore authoritative refresh', () => {
  it('preserves the snapshot, blocks duplicate clicks and publishes the authoritative result', () => {
    const initial = new Subject<CustomerOrder>();
    const refresh = new Subject<CustomerOrder>();
    const execute = vi.fn().mockReturnValueOnce(initial).mockReturnValueOnce(refresh);
    const store = authorizedStore(execute);

    store.load('A'); initial.next(order('A', PaymentStatus.Pending)); store.refresh('A'); store.refresh('A');

    expect(execute).toHaveBeenCalledTimes(2);
    expect(store.snapshot.order?.paymentStatus).toBe(PaymentStatus.Pending);
    expect(store.snapshot.refreshPhase).toBe(CustomerOrderRefreshPhase.Refreshing);

    refresh.next(order('A', PaymentStatus.Approved));
    expect(store.snapshot.order?.paymentStatus).toBe(PaymentStatus.Approved);
    expect(store.snapshot.refreshPhase).toBe(CustomerOrderRefreshPhase.Succeeded);
    store.refresh('A'); expect(execute).toHaveBeenCalledTimes(2); store.ngOnDestroy();
  });

  it('keeps the last snapshot and exposes a retryable closed failure', () => {
    const initial = new Subject<CustomerOrder>();
    const refresh = new Subject<CustomerOrder>();
    const execute = vi.fn().mockReturnValueOnce(initial).mockReturnValueOnce(refresh);
    const store = authorizedStore(execute);
    const pending = order('A', PaymentStatus.Pending);

    store.load('A'); initial.next(pending); store.refresh('A'); refresh.error(new Error('offline'));

    expect(store.snapshot.order).toEqual(pending);
    expect(store.snapshot.refreshPhase).toBe(CustomerOrderRefreshPhase.Failed);
    expect(store.snapshot.errorMessage).not.toBe(''); store.ngOnDestroy();
  });

  it('cancels an obsolete refresh when the route loads another order', () => {
    const initial = new Subject<CustomerOrder>();
    const refresh = new Subject<CustomerOrder>();
    const current = new Subject<CustomerOrder>();
    const execute = vi.fn().mockReturnValueOnce(initial).mockReturnValueOnce(refresh).mockReturnValueOnce(current);
    const store = authorizedStore(execute);

    store.load('A'); initial.next(order('A', PaymentStatus.Pending)); store.refresh('A'); store.load('B');
    current.next(order('B', PaymentStatus.Pending)); refresh.next(order('A', PaymentStatus.Approved));

    expect(store.snapshot.order?.id).toBe('B');
    expect(store.snapshot.refreshPhase).toBe(CustomerOrderRefreshPhase.Idle); store.ngOnDestroy();
  });
});
