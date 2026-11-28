import { CheckoutLoyaltySelection } from './checkout-loyalty-selection';

describe('CheckoutLoyaltySelection boundary', () => {
  const reservationId = '11111111-1111-4111-8111-111111111111';
  it('distinguishes explicit null from missing and preserves the maximum revision as text', () => {
    expect(CheckoutLoyaltySelection.fromWire(null)).toBe(CheckoutLoyaltySelection.None);
    expect(CheckoutLoyaltySelection.fromWire(undefined)).toBe(CheckoutLoyaltySelection.Unknown);
    const wire = { reservationId, expectedReservationRevision: '9223372036854775807' };
    const selection = CheckoutLoyaltySelection.fromWire(wire);
    expect(selection.known).toBe(true);
    expect(selection.toWire()).toEqual(wire);
  });
  it.each([
    {}, {reservationId}, {reservationId, expectedReservationRevision: 1},
    {reservationId, expectedReservationRevision: '01'}, {reservationId, expectedReservationRevision: '-1'},
    {reservationId, expectedReservationRevision: '9223372036854775808'},
    {reservationId, expectedReservationRevision: '0', actorId: '1'},
    {reservationId: '00000000-0000-0000-0000-000000000000', expectedReservationRevision: '0'},
    {reservationId: 'ABCDEFAB-1111-4111-8111-111111111111', expectedReservationRevision: '0'},
  ])('fails closed for corrupt selection %j', wire => {
    const selection = CheckoutLoyaltySelection.fromWire(wire);
    expect(selection).toBe(CheckoutLoyaltySelection.Unknown);
    expect(selection.known).toBe(false);
    expect(() => selection.toWire()).toThrow();
  });
  it('freezes a translated reservation instead of retaining mutable wire data', () => {
    const wire = { reservationId, expectedReservationRevision: '0' };
    const selection = CheckoutLoyaltySelection.fromWire(wire);
    wire.expectedReservationRevision = '1';
    expect(selection.toWire()).toEqual({reservationId, expectedReservationRevision: '0'});
    expect(CheckoutLoyaltySelection.None.toWire()).toBeNull();
  });
});
