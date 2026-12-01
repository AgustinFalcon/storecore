/** A missing or unfamiliar dialog result never authorizes discarding edits. */
export class CatalogDiscardDecision {
  private constructor(readonly wire: string, readonly label: string, readonly permitsDiscard: boolean) {}
  static readonly Continue = new CatalogDiscardDecision('CONTINUE', 'Continuar editando', false);
  static readonly Discard = new CatalogDiscardDecision('DISCARD', 'Descartar cambios', true);
  static readonly Unknown = new CatalogDiscardDecision('UNKNOWN', 'Decisión no reconocida', false);
  static fromWire(raw: unknown): CatalogDiscardDecision {
    return [this.Continue, this.Discard].find(value => value.wire === raw) ?? this.Unknown;
  }
}
