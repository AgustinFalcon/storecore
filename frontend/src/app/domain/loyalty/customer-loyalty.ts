import { CheckoutLoyaltySelection } from '../cart/checkout-loyalty-selection';

export const exact = (raw: unknown, keys: string): raw is Record<string, unknown> => !!raw && typeof raw === 'object' && !Array.isArray(raw) && Object.keys(raw).sort().join(',') === keys.split(',').sort().join(',');
export const decimal = (raw: unknown, positive = false): raw is string => typeof raw === 'string' && /^(0|[1-9][0-9]{0,18})$/.test(raw) && BigInt(raw) <= 9223372036854775807n && (!positive || raw !== '0');
export const uuid = (raw: unknown): raw is string => typeof raw === 'string' && /^(?!00000000-0000-0000-0000-000000000000)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(raw);
const hash = (raw: unknown): raw is string => typeof raw === 'string' && /^[0-9a-f]{64}$/.test(raw);
const instant = (raw: unknown): raw is string => typeof raw === 'string' && /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$/.test(raw) && Number.isFinite(Date.parse(raw)) && new Date(raw).toISOString().replace('.000Z', 'Z') === raw;

export class ReservationState {
  private constructor(readonly wire: string, readonly label: string, private readonly evidenceRevision: bigint | null) {}
  static readonly Quoted = new ReservationState('QUOTED', 'Puntos reservados', 0n);
  static readonly PaymentPending = new ReservationState('PAYMENT_PENDING', 'Pago pendiente', 1n);
  static readonly Reconciliation = new ReservationState('RECONCILIATION_REQUIRED', 'Requiere conciliación', 2n);
  static readonly Committed = new ReservationState('COMMITTED', 'Canje confirmado', null);
  static readonly Released = new ReservationState('RELEASED', 'Puntos liberados', 1n);
  static readonly Expired = new ReservationState('EXPIRED', 'Reserva vencida', 1n);
  static readonly Unknown = new ReservationState('UNKNOWN', 'Reserva no disponible', null);
  static fromWire(raw: unknown): ReservationState { return [this.Quoted, this.PaymentPending, this.Reconciliation, this.Committed, this.Released, this.Expired].find(value => value.wire === raw) ?? this.Unknown; }
  acceptsEvidenceRevision(revision: string): boolean { return this.evidenceRevision !== null && this.evidenceRevision === BigInt(revision); }
  get cancellable(): boolean { return this === ReservationState.Quoted; }
}
export class LoyaltyOperation {
  private constructor(readonly wire: string, readonly aggregate: string) {}
  static readonly Create = new LoyaltyOperation('CREATE_RESERVATION', 'WALLET');
  static readonly Cancel = new LoyaltyOperation('CANCEL_RESERVATION', 'RESERVATION');
  static readonly Unknown = new LoyaltyOperation('UNKNOWN', 'UNKNOWN');
  static fromWire(raw: unknown): LoyaltyOperation { return [this.Create, this.Cancel].find(value => value.wire === raw) ?? this.Unknown; }
}
export class LoyaltyOutcome {
  private constructor(readonly wire: string) {}
  static readonly Applied = new LoyaltyOutcome('APPLIED');
  static readonly InsufficientBalance = new LoyaltyOutcome('INSUFFICIENT_BALANCE');
  static readonly RevisionConflict = new LoyaltyOutcome('REVISION_CONFLICT');
  static readonly InvalidState = new LoyaltyOutcome('INVALID_STATE');
  static readonly InvalidDefinition = new LoyaltyOutcome('INVALID_DEFINITION');
  static readonly PolicyMismatch = new LoyaltyOutcome('POLICY_MISMATCH');
  static readonly CartChanged = new LoyaltyOutcome('CART_CHANGED');
  static readonly Ineligible = new LoyaltyOutcome('INELIGIBLE');
  static readonly StackingForbidden = new LoyaltyOutcome('STACKING_FORBIDDEN');
  static readonly Reconciliation = new LoyaltyOutcome('RECONCILIATION_REQUIRED');
  static readonly RevisionExhausted = new LoyaltyOutcome('REVISION_EXHAUSTED');
  static readonly Unknown = new LoyaltyOutcome('UNKNOWN');
  static fromWire(raw: unknown): LoyaltyOutcome { return [this.Applied, this.InsufficientBalance, this.RevisionConflict, this.InvalidState, this.InvalidDefinition, this.PolicyMismatch, this.CartChanged, this.Ineligible, this.StackingForbidden, this.Reconciliation, this.RevisionExhausted].find(value => value.wire === raw) ?? this.Unknown; }
}
export class LoyaltyRecoveryState {
  private constructor(readonly label: string, readonly blocksNewCommand: boolean) {}
  static readonly Clear = new LoyaltyRecoveryState('', false);
  static readonly Pending = new LoyaltyRecoveryState('Consultando comprobante privado', true);
  static readonly Uncertain = new LoyaltyRecoveryState('Resultado pendiente. Consultá el comprobante antes de reintentar.', true);
  static readonly Missing = new LoyaltyRecoveryState('Comprobante no disponible. El comando puede haberse aplicado; conservamos el mismo intento.', true);
  static readonly Corrupt = new LoyaltyRecoveryState('Evidencia no disponible. No se puede iniciar otro comando.', true);
}
export interface LoyaltyWallet {
  readonly walletId: string; readonly revision: string; readonly availablePoints: string;
  readonly heldPoints: string; readonly recoveryPendingPoints: string;
  readonly nextExpiryAt: string | null; readonly nextExpiryPoints: string;
}
export function walletFromWire(raw: unknown): LoyaltyWallet | null {
  if (!exact(raw, 'walletId,revision,policyVersion,availablePoints,heldPoints,recoveryPendingPoints,nextExpiryAt,nextExpiryPoints') || !decimal(raw['walletId'], true) || raw['policyVersion'] !== 'loyalty-policy-v1' || !['revision','availablePoints','heldPoints','recoveryPendingPoints','nextExpiryPoints'].every(key => decimal(raw[key])) || !(raw['nextExpiryAt'] === null || instant(raw['nextExpiryAt']))) return null;
  if (raw['recoveryPendingPoints'] !== '0' || BigInt(raw['nextExpiryPoints'] as string) > BigInt(raw['availablePoints'] as string) || (raw['nextExpiryAt'] === null) !== (raw['nextExpiryPoints'] === '0')) return null;
  return Object.freeze({ walletId: raw['walletId'], revision: raw['revision'] as string, availablePoints: raw['availablePoints'] as string,
    heldPoints: raw['heldPoints'] as string, recoveryPendingPoints: raw['recoveryPendingPoints'] as string,
    nextExpiryAt: raw['nextExpiryAt'] as string | null, nextExpiryPoints: raw['nextExpiryPoints'] as string });
}
export class LoyaltyReservation {
  static readonly Unknown = new LoyaltyReservation(false, '', '', ReservationState.Unknown, '', null);
  private constructor(readonly known: boolean, readonly id: string, readonly revision: string, readonly state: ReservationState, readonly points: string, readonly fingerprint: string | null, readonly discountMinor: string | null = null) { Object.freeze(this); }
  get selection(): CheckoutLoyaltySelection { return this.fingerprint && this.state === ReservationState.Quoted ? CheckoutLoyaltySelection.fromWire({ reservationId: this.id, expectedReservationRevision: this.revision }) : CheckoutLoyaltySelection.Unknown; }
  static fromWire(raw: unknown): LoyaltyReservation {
    if (!exact(raw, 'reservationId,revision,state,policyVersion,points,createdAt,expiresAt,cartIdentity,quote') || !uuid(raw['reservationId']) || !decimal(raw['revision']) || !decimal(raw['points'], true) || raw['policyVersion'] !== 'loyalty-policy-v1' || !instant(raw['createdAt']) || !instant(raw['expiresAt']) || raw['createdAt'] >= raw['expiresAt']) return this.Unknown;
    const state = ReservationState.fromWire(raw['state']);
    if (state === ReservationState.Unknown || !state.acceptsEvidenceRevision(raw['revision'])) return this.Unknown;
    if (Date.parse(raw['expiresAt']) - Date.parse(raw['createdAt']) !== 900_000) return this.Unknown;
    const identity = raw['cartIdentity'];
    let fingerprint: string | null = null;
    if (exact(identity, 'kind,cartFingerprint') && identity['kind'] === 'FINGERPRINT' && hash(identity['cartFingerprint'])) fingerprint = identity['cartFingerprint'];
    else if (!exact(identity, 'kind,cartRevision') || identity['kind'] !== 'LEGACY_REVISION' || !decimal(identity['cartRevision'])) return this.Unknown;
    const quote = raw['quote'];
    if (quote === null) { if (fingerprint) return this.Unknown; }
    else {
      if (!fingerprint) return this.Unknown;
      if (!exact(quote, 'snapshotRevision,quoteHash,currency,walletRevisionBefore,walletRevisionAfter,eligiblePreRedemptionMinor,selectedPoints,monetaryDiscountMinor,cap') || !hash(quote['quoteHash']) || quote['currency'] !== 'ARS' || !['snapshotRevision','walletRevisionBefore','walletRevisionAfter','eligiblePreRedemptionMinor'].every(key => decimal(quote[key])) || !decimal(quote['selectedPoints'], true) || quote['selectedPoints'] !== raw['points'] || !decimal(quote['monetaryDiscountMinor'], true)) return this.Unknown;
      const cap = quote['cap'];
      if (!exact(cap, 'availablePoints,merchandisePoints,tenPercentPoints,policyLimitPoints,maximumPoints') || !Object.values(cap).every(value => decimal(value))) return this.Unknown;
      const eligible = BigInt(quote['eligiblePreRedemptionMinor'] as string), selected = BigInt(quote['selectedPoints']), before = BigInt(quote['walletRevisionBefore'] as string), after = BigInt(quote['walletRevisionAfter'] as string);
      const available = BigInt(cap['availablePoints'] as string), merchandise = BigInt(cap['merchandisePoints'] as string), percentage = BigInt(cap['tenPercentPoints'] as string), limit = BigInt(cap['policyLimitPoints'] as string), maximum = BigInt(cap['maximumPoints'] as string);
      if (after !== before + 1n || merchandise !== eligible / 100n || percentage !== eligible / 1000n || limit !== 10_000n || maximum !== [available, merchandise, percentage, limit].reduce((minimum, value) => value < minimum ? value : minimum) || selected > maximum || BigInt(quote['monetaryDiscountMinor'] as string) !== selected * 100n) return this.Unknown;
    }
    return new LoyaltyReservation(true, raw['reservationId'], raw['revision'], state, raw['points'], fingerprint, quote === null ? null : (quote as Record<string, unknown>)['monetaryDiscountMinor'] as string);
  }
}
export class LoyaltyCommand {
  static readonly Unknown = new LoyaltyCommand('', LoyaltyOperation.Unknown, '', Object.freeze({}));
  private constructor(readonly id: string, readonly operation: LoyaltyOperation, readonly aggregateId: string, readonly body: Readonly<Record<string, unknown>>) { Object.freeze(this); }
  get known(): boolean { return this.operation !== LoyaltyOperation.Unknown; }
  static quote(id: unknown, walletId: unknown, raw: unknown): LoyaltyCommand {
    return uuid(id) && decimal(walletId, true) && exact(raw, 'cartFingerprint,expectedWalletRevision,points') && hash(raw['cartFingerprint']) && decimal(raw['expectedWalletRevision']) && decimal(raw['points'], true) ? new LoyaltyCommand(id, LoyaltyOperation.Create, walletId, Object.freeze({ ...raw })) : this.Unknown;
  }
  static cancel(id: unknown, reservationId: unknown, revision: unknown): LoyaltyCommand { return uuid(id) && uuid(reservationId) && decimal(revision) ? new LoyaltyCommand(id, LoyaltyOperation.Cancel, reservationId, Object.freeze({ operation: 'CANCEL', expectedReservationRevision: revision })) : this.Unknown; }
  toJournal(): unknown { return { id: this.id, operation: this.operation.wire, aggregateId: this.aggregateId, body: this.body }; }
  static fromJournal(raw: unknown): LoyaltyCommand {
    if (!exact(raw, 'id,operation,aggregateId,body')) return this.Unknown;
    const operation = LoyaltyOperation.fromWire(raw['operation']);
    if (operation === LoyaltyOperation.Create) return this.quote(raw['id'], raw['aggregateId'], raw['body']);
    if (operation === LoyaltyOperation.Cancel && exact(raw['body'], 'operation,expectedReservationRevision') && raw['body']['operation'] === 'CANCEL') return this.cancel(raw['id'], raw['aggregateId'], raw['body']['expectedReservationRevision']);
    return this.Unknown;
  }
}
const canonical = (raw: unknown): string => JSON.stringify(raw, (_key, value) => value && typeof value === 'object' && !Array.isArray(value) ? Object.fromEntries(Object.keys(value).sort().map(key => [key, value[key]])) : value);
interface Snapshot { readonly version: number; readonly walletId: string; readonly reservation: LoyaltyReservation | null; readonly raw: Record<string, unknown>; }
function snapshot(raw: unknown): Snapshot | null {
  if (exact(raw, 'schemaVersion,snapshotType,wallet,reservation') && raw['schemaVersion'] === 2 && raw['snapshotType'] === 'CUSTOMER_RESERVATION_COMMAND') {
    const wallet = walletFromWire(raw['wallet']), reservation = raw['reservation'] === null ? null : LoyaltyReservation.fromWire(raw['reservation']);
    return wallet && (reservation === null || reservation.known) ? { version: 2, walletId: wallet.walletId, reservation, raw } : null;
  }
  if (exact(raw, 'schemaVersion,snapshotType,walletId,revision,policyVersion,at,createdReservationId') && raw['schemaVersion'] === 1 && raw['snapshotType'] === 'LEGACY_WALLET_COMMAND' && decimal(raw['walletId'], true) && decimal(raw['revision']) && raw['policyVersion'] === 'loyalty-policy-v1' && instant(raw['at']) && (raw['createdReservationId'] === null || uuid(raw['createdReservationId']))) return { version: 1, walletId: raw['walletId'], reservation: null, raw };
  if (exact(raw, 'schemaVersion,snapshotType,reservationId,walletId,walletRevision,revision,state,policyVersion,points,createdAt,expiresAt,at,cartIdentity') && raw['schemaVersion'] === 1 && raw['snapshotType'] === 'LEGACY_RESERVATION_COMMAND' && decimal(raw['walletId'], true) && decimal(raw['walletRevision']) && instant(raw['at'])) {
    const reservation = LoyaltyReservation.fromWire({ reservationId: raw['reservationId'], revision: raw['revision'], state: raw['state'], policyVersion: raw['policyVersion'], points: raw['points'], createdAt: raw['createdAt'], expiresAt: raw['expiresAt'], cartIdentity: raw['cartIdentity'], quote: null });
    if (reservation.known && reservation.fingerprint === null) return { version: 1, walletId: raw['walletId'], reservation, raw };
  }
  return null;
}
export class LoyaltyReceipt {
  static readonly Unknown = new LoyaltyReceipt(false, '', '', LoyaltyOperation.Unknown, '', LoyaltyOutcome.Unknown, null);
  private constructor(readonly known: boolean, readonly id: string, readonly actorId: string, readonly operation: LoyaltyOperation, readonly aggregateId: string, readonly outcome: LoyaltyOutcome, readonly reservation: LoyaltyReservation | null, private readonly beforeRevision = '', private readonly beforeWalletRevision = '') { Object.freeze(this); }
  matches(command: LoyaltyCommand, actor: string): boolean {
    if (!this.known || this.id !== command.id || this.actorId !== actor || this.operation !== command.operation || this.aggregateId !== command.aggregateId) return false;
    if (this.operation === LoyaltyOperation.Cancel) return this.outcome !== LoyaltyOutcome.Applied || this.beforeRevision === command.body['expectedReservationRevision'];
    return this.outcome !== LoyaltyOutcome.Applied || !this.reservation || this.reservation.fingerprint === command.body['cartFingerprint'] && this.reservation.points === command.body['points'];
  }
  static fromWire(raw: unknown): LoyaltyReceipt {
    if (!exact(raw, 'commandId,realm,actorId,operation,aggregateType,aggregateId,outcome,originalHttpStatus,before,after,recordedAt') || !uuid(raw['commandId']) || raw['realm'] !== 'CUSTOMER' || !decimal(raw['actorId'], true) || !instant(raw['recordedAt'])) return this.Unknown;
    const operation = LoyaltyOperation.fromWire(raw['operation']), outcome = LoyaltyOutcome.fromWire(raw['outcome']);
    if (operation === LoyaltyOperation.Unknown || outcome === LoyaltyOutcome.Unknown || raw['aggregateType'] !== operation.aggregate || (operation === LoyaltyOperation.Create ? !decimal(raw['aggregateId'], true) : !uuid(raw['aggregateId'])) || raw['originalHttpStatus'] !== (outcome === LoyaltyOutcome.Applied ? '200' : '409')) return this.Unknown;
    const before = snapshot(raw['before']), after = snapshot(raw['after']);
    if (!before || !after || before.version !== after.version || before.raw['snapshotType'] !== after.raw['snapshotType'] || before.walletId !== after.walletId) return this.Unknown;
    if (outcome !== LoyaltyOutcome.Applied && canonical(before.raw) !== canonical(after.raw)) return this.Unknown;
    if (before.version === 2 && outcome === LoyaltyOutcome.Applied) {
      const oldWallet = before.raw['wallet'] as Record<string, unknown>, newWallet = after.raw['wallet'] as Record<string, unknown>;
      if (BigInt(newWallet['revision'] as string) !== BigInt(oldWallet['revision'] as string) + 1n) return this.Unknown;
      if (operation === LoyaltyOperation.Create) {
        if (!after.reservation || after.reservation.state !== ReservationState.Quoted || after.reservation.fingerprint === null || (after.raw['reservation'] as Record<string, unknown>)['createdAt'] !== raw['recordedAt']) return this.Unknown;
        const points = BigInt(after.reservation.points);
        if (BigInt(newWallet['heldPoints'] as string) !== BigInt(oldWallet['heldPoints'] as string) + points || BigInt(newWallet['availablePoints'] as string) !== BigInt(oldWallet['availablePoints'] as string) - points) return this.Unknown;
      } else {
        if (!before.reservation) return this.Unknown;
        const points = BigInt(before.reservation.points), restored = BigInt(newWallet['availablePoints'] as string) - BigInt(oldWallet['availablePoints'] as string);
        if (BigInt(newWallet['heldPoints'] as string) + points !== BigInt(oldWallet['heldPoints'] as string) || restored < 0n || restored > points) return this.Unknown;
      }
    }
    if (before.version === 1) {
      if (before.raw['at'] !== raw['recordedAt'] || after.raw['at'] !== raw['recordedAt']) return this.Unknown;
      if (operation === LoyaltyOperation.Create && outcome === LoyaltyOutcome.Applied && BigInt(after.raw['revision'] as string) !== BigInt(before.raw['revision'] as string) + 1n) return this.Unknown;
    }
    if (operation === LoyaltyOperation.Cancel) {
      const reservationEvidence = (value: Snapshot) => value.version === 2 ? value.raw['reservation'] as Record<string, unknown> : value.raw;
      const immutable = (value: Snapshot) => Object.fromEntries(Object.entries(reservationEvidence(value)).filter(([key]) => !['state', 'revision', 'walletRevision', 'at'].includes(key)));
      if (!before.reservation || !after.reservation || canonical(immutable(before)) !== canonical(immutable(after))) return this.Unknown;
    }
    if (operation === LoyaltyOperation.Create) {
      if (after.version === 2 && outcome === LoyaltyOutcome.Applied && after.reservation) {
        const oldWallet = before.raw['wallet'] as Record<string, unknown>, newWallet = after.raw['wallet'] as Record<string, unknown>;
        const quote = (after.raw['reservation'] as Record<string, unknown>)['quote'] as Record<string, unknown>;
        if (!quote || quote['walletRevisionBefore'] !== oldWallet['revision'] || quote['walletRevisionAfter'] !== newWallet['revision'] || BigInt(newWallet['revision'] as string) !== BigInt(oldWallet['revision'] as string) + 1n) return this.Unknown;
      }
      if (after.version === 1 && outcome === LoyaltyOutcome.Applied && (!uuid(after.raw['createdReservationId']) || before.raw['createdReservationId'] !== null)) return this.Unknown;
      if (before.walletId !== raw['aggregateId'] || before.reservation !== null || (after.version === 2 && (outcome === LoyaltyOutcome.Applied ? !after.reservation || after.reservation.state !== ReservationState.Quoted : after.reservation !== null)) || (after.version === 1 && after.raw['snapshotType'] !== 'LEGACY_WALLET_COMMAND')) return this.Unknown;
    } else if (!before.reservation || !after.reservation || before.reservation.id !== raw['aggregateId'] || after.reservation.id !== raw['aggregateId'] || before.reservation.points !== after.reservation.points || before.reservation.fingerprint !== after.reservation.fingerprint || (outcome === LoyaltyOutcome.Applied && (!before.reservation.state.cancellable || after.reservation.state !== ReservationState.Released || BigInt(after.reservation.revision) !== BigInt(before.reservation.revision) + 1n))) return this.Unknown;
    return new LoyaltyReceipt(true, raw['commandId'], raw['actorId'], operation, raw['aggregateId'] as string, outcome, after.version === 2 ? after.reservation : null, before.reservation?.revision ?? '', before.version === 2 ? (before.raw['wallet'] as Record<string, unknown>)['revision'] as string : '');
  }
}
