import { FulfillmentOperation, FulfillmentOperationSlots, FulfillmentTransportState } from './fulfillment-operation';

describe('FulfillmentOperation', () => {
  it('owns local labels and interaction rules', () => {
    expect(FulfillmentOperation.Available.maySend).toBe(true);
    for (const state of [FulfillmentOperation.Queued, FulfillmentOperation.Sending, FulfillmentOperation.Reading, FulfillmentOperation.ReadFailed]) {
      expect(state.maySend).toBe(false);
      expect(state.label.length).toBeGreaterThan(0);
    }
    expect(FulfillmentOperation.ReadFailed.mayRead).toBe(true);
    expect(FulfillmentOperation.Reading.mayRead).toBe(false);
    expect(FulfillmentOperation.NotApplied.label).toBe('Sin aplicar; podés volver a intentar');
    expect(FulfillmentOperation.NotApplied.maySend).toBe(true);
    expect(FulfillmentOperation.Applied.maySend).toBe(true);
    expect(FulfillmentOperation.NoAction.label).toBe('Sin acciones disponibles');
    expect(FulfillmentOperation.NoAction.maySend).toBe(false);
    expect(FulfillmentTransportState.Ready.canResume).toBe(false);
    expect(FulfillmentTransportState.Renewing.canResume).toBe(false);
    expect(FulfillmentTransportState.Failed.canResume).toBe(true);
  });
  it('acquires the same order slot for shipment and RMA in either order', () => {
    for (const first of ['shipment', 'rma']) {
      const slots = new FulfillmentOperationSlots();
      expect(slots.acquire('A', 1), first).toBe(true);
      expect(slots.acquire('A', 2)).toBe(false);
      expect(slots.acquire('B', 3)).toBe(true);
      slots.release('A', 2);
      expect(slots.owns('A', 1)).toBe(true);
      slots.release('A', 1);
      expect(slots.acquire('A', 4)).toBe(true);
    }
  });
});
