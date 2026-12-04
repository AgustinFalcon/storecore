import { OrderFactReason, OrderFactState, OrderTimelineKind } from '../../domain/order/order-projection';
import { mapAdminOrder, mapCustomerOrder } from './http-mappers';

describe('historical order instant boundary', () => {
  const valid = ['2026-11-08T02:30:00Z', '2026-11-08T04:30:00+02:00', '2026-11-07T23:30:00-03:00', '2026-11-08T02:30:00.123456Z'];
  const invalid: unknown[] = [null, undefined, '', 'invalid', 123, '2026-11-08', '2026-11-08T02:30:00', '2026-11-08 02:30:00Z', '2026-02-30T02:30:00Z', '2026-11-08T25:30:00Z', '2026-11-08T02:30:00+25:00'];

  it('preserves admitted UTC and numeric-offset instants for either realm', () => {
    for (const map of [mapCustomerOrder, mapAdminOrder]) {
      for (const instant of valid) {
        expect(map({ createdAt: instant, updatedAt: instant })).toMatchObject({ createdAt: instant, updatedAt: instant });
      }
    }
  });

  it('rejects missing, malformed and ambiguous creation/update timestamps', () => {
    for (const map of [mapCustomerOrder, mapAdminOrder]) {
      for (const instant of invalid) {
        expect(map({ createdAt: instant, updatedAt: instant })).toMatchObject({ createdAt: null, updatedAt: null });
      }
    }
  });

  it('keeps invalid timeline evidence behind the unavailable fact boundary', () => {
    for (const map of [mapCustomerOrder, mapAdminOrder]) {
      for (const instant of invalid) {
        const timeline = map({ timeline: { state: OrderFactState.Known.wire, value: [
          { id: 'recorded-event', kind: OrderTimelineKind.Unknown.wire, occurredAt: instant },
        ] } }).timeline;
        expect(timeline).toEqual({ state: OrderFactState.Unavailable, value: null, reason: OrderFactReason.SourceContradictory });
      }
    }
  });
});
