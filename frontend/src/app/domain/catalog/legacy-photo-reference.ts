/** Presentation value for the existing HTTPS/application-asset catalog contract. */
export class LegacyPhotoReference {
  private constructor(readonly value: string | null) {}
  static readonly Unknown = new LegacyPhotoReference(null);
  get valid(): boolean { return this !== LegacyPhotoReference.Unknown; }
  static fromWire(raw: unknown): LegacyPhotoReference {
    if (typeof raw !== 'string') return this.Unknown;
    const value = raw.trim();
    if (!value || /[\s\\]/.test(value)) return this.Unknown;
    if (/^\/assets\/[A-Za-z0-9._/-]+\.(?:avif|gif|jpe?g|png|svg|webp)$/.test(value) && !value.split('/').includes('..')) return new LegacyPhotoReference(value);
    if (!value.startsWith('https://')) return this.Unknown;
    try {
      const url = new URL(value);
      return url.hostname && !url.username && !url.password ? new LegacyPhotoReference(value) : this.Unknown;
    } catch { return this.Unknown; }
  }
}
