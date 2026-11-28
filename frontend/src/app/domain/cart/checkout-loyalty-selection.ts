export interface ReservationSelectionWire {
  readonly reservationId: string;
  readonly expectedReservationRevision: string;
}

/** A checkout choice is explicit none, an exact reservation, or non-actionable unknown. */
export class CheckoutLoyaltySelection {
  static readonly Unknown = new CheckoutLoyaltySelection(false, null, 'Selección de puntos no disponible');
  static readonly None = new CheckoutLoyaltySelection(true, null, 'Sin usar puntos');

  private constructor(
    readonly known: boolean,
    private readonly reservation: ReservationSelectionWire | null,
    readonly label: string,
  ) { Object.freeze(this); }

  static fromWire(value: unknown): CheckoutLoyaltySelection {
    if (value === null) return this.None;
    if (!value || typeof value !== 'object' || Array.isArray(value)) return this.Unknown;
    const fields = Object.keys(value);
    if (fields.length !== 2 || !fields.includes('reservationId') || !fields.includes('expectedReservationRevision')) return this.Unknown;
    const { reservationId, expectedReservationRevision } = value as Record<string, unknown>;
    if (typeof reservationId !== 'string' || !/^(?!00000000-0000-0000-0000-000000000000)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(reservationId)
      || typeof expectedReservationRevision !== 'string' || !/^(0|[1-9][0-9]{0,18})$/.test(expectedReservationRevision)
      || BigInt(expectedReservationRevision) > 9223372036854775807n) return this.Unknown;
    return new CheckoutLoyaltySelection(true, Object.freeze({ reservationId, expectedReservationRevision }), 'Usar reserva de puntos');
  }

  get totalLabel(): string { return this.known && this.reservation !== null ? 'Total antes de aplicar puntos' : 'Total'; }

  toWire(): ReservationSelectionWire | null {
    if (!this.known) throw new Error(this.label);
    return this.reservation;
  }
}
