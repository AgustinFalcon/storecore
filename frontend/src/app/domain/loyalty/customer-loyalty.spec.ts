import { LoyaltyCommand, LoyaltyReceipt, LoyaltyReservation, LoyaltyRecoveryState, walletFromWire } from './customer-loyalty';
import { wallet, reservation, receipt, commandId } from './customer-loyalty.fixtures';

describe('CUSTOMER loyalty exact boundary', () => {
  it('preserves validated wallet magnitudes and expiry for the read-only summary', () => {
    const raw = {...wallet(), availablePoints:'9223372036854775807', heldPoints:'9007199254740993', nextExpiryAt:'2027-01-01T00:00:00Z', nextExpiryPoints:'42'};
    expect(walletFromWire(raw)).toMatchObject({availablePoints:raw.availablePoints, heldPoints:raw.heldPoints, recoveryPendingPoints:'0', nextExpiryAt:raw.nextExpiryAt, nextExpiryPoints:'42'});
  });
  it('keeps signed Long magnitudes as text and derives selectable reservation only from v2 after', () => {
    const parsed = LoyaltyReceipt.fromWire(receipt());
    expect(parsed.known).toBe(true);
    expect(parsed.reservation?.selection.toWire()).toEqual({ reservationId: reservation().reservationId, expectedReservationRevision: '0' });
    expect(parsed.reservation?.points).toBe('100');
  });
  it.each([{}, { ...receipt(), actorId: 1 }, { ...receipt(), realm: 'USER' }, { ...receipt(), outcome: 'FUTURE' },
    { ...receipt(), after: { ...receipt().after, schemaVersion: 3 } },
    { ...receipt(), after: { ...receipt().after, wallet: { ...wallet(), revision: '9' } } },
    { ...receipt(), providerPayload: {} }, { ...receipt(), originalHttpStatus: 201 },
    { ...receipt(), after: { ...receipt().after, wallet: { ...wallet(), availablePoints: '9223372036854775808' } } },
    { ...receipt(), after: { ...receipt().after, wallet: { ...receipt().after.wallet, heldPoints: '99' } } },
  ])('rejects unknown, future and noncanonical receipt %j', raw => expect(LoyaltyReceipt.fromWire(raw).known).toBe(false));
  it('rejects legacy quote guesses, extra fields and unknown state', () => {
    expect(LoyaltyReservation.fromWire({ ...reservation(), quote: null }).known).toBe(false);
    expect(LoyaltyReservation.fromWire({ ...reservation(), state: 'FUTURE' }).known).toBe(false);
    expect(LoyaltyReservation.fromWire({ ...reservation(), allocations: [] }).known).toBe(false);
    const legacy = LoyaltyReservation.fromWire({ ...reservation(), cartIdentity: { kind: 'LEGACY_REVISION', cartRevision: '7' }, quote: null });
    expect(legacy.known).toBe(true);
    expect(legacy.selection.known).toBe(false);
    expect(LoyaltyReservation.fromWire({ ...reservation(), cartIdentity: { kind: 'LEGACY_REVISION', cartRevision: '7' } }).known).toBe(false);
  });
  it.each([
    { ...reservation(), expiresAt: '2026-11-28T12:14:59Z' },
    { ...reservation(), revision: '1' },
    { ...reservation(), quote: { ...reservation().quote, monetaryDiscountMinor: '1' } },
    { ...reservation(), quote: { ...reservation().quote, cap: { ...reservation().quote.cap, maximumPoints: '99' } } },
  ])('fails closed on contradictory current reservation evidence %j', raw => {
    expect(LoyaltyReservation.fromWire(raw).known).toBe(false);
  });
  it('validates exact quote and cancel command bodies before posting', () => {
    const quote = LoyaltyCommand.quote(commandId, '42', { cartFingerprint: 'a'.repeat(64), expectedWalletRevision: '7', points: '100' });
    expect(quote.known).toBe(true);
    expect(quote.body).toEqual({ cartFingerprint: 'a'.repeat(64), expectedWalletRevision: '7', points: '100' });
    expect(LoyaltyCommand.quote(commandId, '42', { cartFingerprint: 'a'.repeat(64), expectedWalletRevision: 7, points: '100' }).known).toBe(false);
    expect(LoyaltyCommand.cancel(commandId, reservation().reservationId, '0').body).toEqual({ operation: 'CANCEL', expectedReservationRevision: '0' });
    expect(LoyaltyRecoveryState.Missing.blocksNewCommand).toBe(true);
  });
});

describe('historical CUSTOMER receipt union', () => {
  it('keeps V1 CREATE redacted and nonselectable without inventing current wallet or quote', () => {
    const before = {schemaVersion:1,snapshotType:'LEGACY_WALLET_COMMAND',walletId:'42',revision:'6',policyVersion:'loyalty-policy-v1',at:'2026-11-28T12:00:00Z',createdReservationId:null};
    const after = {...before,revision:'7',createdReservationId:reservation().reservationId};
    const parsed = LoyaltyReceipt.fromWire({...receipt(),before,after});
    expect(parsed.known).toBe(true); expect(parsed.reservation).toBeNull();
    expect(LoyaltyReceipt.fromWire({...receipt(),before,after:{...after,lots:[]}}).known).toBe(false);
    expect(LoyaltyReceipt.fromWire({...receipt(),before,after:receipt().after}).known).toBe(false);
  });
  it('validates exact legacy CANCEL and rejects mixed/cross-identity/contradictory transitions', () => {
    const before = {schemaVersion:1,snapshotType:'LEGACY_RESERVATION_COMMAND',reservationId:reservation().reservationId,walletId:'42',walletRevision:'7',revision:'0',state:'QUOTED',policyVersion:'loyalty-policy-v1',points:'100',createdAt:'2026-11-28T12:00:00Z',expiresAt:'2026-11-28T12:15:00Z',at:'2026-11-28T12:00:00Z',cartIdentity:{kind:'LEGACY_REVISION',cartRevision:'8'}};
    const after = {...before,revision:'1',state:'RELEASED'};
    const wire = {...receipt(),operation:'CANCEL_RESERVATION',aggregateType:'RESERVATION',aggregateId:before.reservationId,before,after};
    expect(LoyaltyReceipt.fromWire(wire).known).toBe(true);
    expect(LoyaltyReceipt.fromWire(wire).reservation).toBeNull();
    expect(LoyaltyReceipt.fromWire({...wire,after:{...after,reservationId:commandId}}).known).toBe(false);
    expect(LoyaltyReceipt.fromWire({...wire,after:{...after,state:'COMMITTED'}}).known).toBe(false);
    expect(LoyaltyReceipt.fromWire({...wire,after:{...after,revision:'4'}}).known).toBe(false);
  });
  it('accepts v2 cancel and matches the exact expected revision', () => {
    const original = receipt(); const afterReservation = {...reservation(),state:'RELEASED',revision:'1'};
    const parsed = LoyaltyReceipt.fromWire({...original,operation:'CANCEL_RESERVATION',aggregateType:'RESERVATION',aggregateId:reservation().reservationId,before:{...original.after},after:{...original.after,wallet:{...original.after.wallet,revision:'9',availablePoints:'1000',heldPoints:'0'},reservation:afterReservation}});
    expect(parsed.matches(LoyaltyCommand.cancel(commandId,reservation().reservationId,'0'),'9')).toBe(true);
    expect(parsed.matches(LoyaltyCommand.cancel(commandId,reservation().reservationId,'1'),'9')).toBe(false);
    expect(parsed.reservation?.selection.known).toBe(false);
  });
  it('correlates a durable stale cancel conflict without pretending the stale CAS matched current state', () => {
    const original = receipt();
    const currentReservation = { ...reservation(), state: 'RELEASED', revision: '1' };
    const snapshot = { ...original.after, reservation: currentReservation };
    const parsed = LoyaltyReceipt.fromWire({ ...original, operation: 'CANCEL_RESERVATION', aggregateType: 'RESERVATION', aggregateId: reservation().reservationId, outcome: 'REVISION_CONFLICT', originalHttpStatus: '409', before: snapshot, after: snapshot });
    expect(parsed.known).toBe(true);
    expect(parsed.matches(LoyaltyCommand.cancel(commandId, reservation().reservationId, '0'), '9')).toBe(true);
  });
  it('correlates an applied quote after authoritative expiry materialization advanced the wallet revision', () => {
    const original = receipt();
    const beforeWallet = { ...wallet(), revision: '8' };
    const afterReservation = { ...reservation(), quote: { ...reservation().quote, walletRevisionBefore: '8', walletRevisionAfter: '9' } };
    const parsed = LoyaltyReceipt.fromWire({ ...original, before: { ...original.before, wallet: beforeWallet }, after: { ...original.after, wallet: { ...beforeWallet, revision: '9', availablePoints: '900', heldPoints: '100' }, reservation: afterReservation } });
    expect(parsed.known).toBe(true);
    expect(parsed.matches(LoyaltyCommand.quote(commandId, '42', { cartFingerprint: 'a'.repeat(64), expectedWalletRevision: '7', points: '100' }), '9')).toBe(true);
  });
});
