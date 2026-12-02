import { OrderStatus } from '../../domain/order/commerce-states';
import { firstOrderPage } from '../../domain/order/order-projection';
import { CustomerOrderEmptyState as State } from './customer-order-empty-state';

describe('CustomerOrderEmptyState', () => {
  it('distinguishes first page, typed filters, and later pages', () => {
    expect(State.fromQuery(firstOrderPage, 0, false, '', 0)).toBe(State.NoOrders);
    expect(State.fromQuery({ ...firstOrderPage, orderStatus: OrderStatus.Paid }, 0, false, '', 0)).toBe(State.NoMatches);
    expect(State.fromQuery({ ...firstOrderPage, orderStatus: OrderStatus.Paid, page: 2 }, 50, false, '', 0)).toBe(State.EmptyPage);
  });

  it('does not assert an empty account during loading, errors, populated or contradictory evidence', () => {
    expect(State.fromQuery(firstOrderPage, 0, true, '', 0)).toBe(State.Hidden);
    expect(State.fromQuery(firstOrderPage, 0, false, 'network', 0)).toBe(State.Hidden);
    expect(State.fromQuery(firstOrderPage, 1, false, '', 1)).toBe(State.Hidden);
    expect(State.fromQuery(firstOrderPage, 1, false, '', 0)).toBe(State.Unknown);
    expect(State.fromQuery({ ...firstOrderPage, page: 1 }, 100, false, '', 0)).toBe(State.Unknown);
    expect(State.fromQuery({ ...firstOrderPage, orderStatus: OrderStatus.Unknown }, 0, false, '', 0)).toBe(State.Unknown);
    expect(State.fromQuery({ ...firstOrderPage, page: -1 }, 0, false, '', 0)).toBe(State.Unknown);
    expect(State.Unknown.label).not.toContain('cuenta');
  });
});
