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
    // Accept a conservative URI subset shared by Java URI and WHATWG URL.
    // Never let URL silently encode a host/path that the writer sends unchanged.
    if (!/^[A-Za-z0-9\-._~:/?#@!$&'()*+,;=%]+$/.test(value) || /%(?![0-9A-Fa-f]{2})/.test(value) || value.indexOf('#') !== value.lastIndexOf('#')) return this.Unknown;
    const authority = value.slice('https://'.length).split(/[/?#]/, 1)[0];
    const match = /^([A-Za-z0-9.-]+)(?::[0-9]+)?$/.exec(authority);
    if (!match) return this.Unknown;
    const host = match[1];
    const labels = host.replace(/\.$/, '').split('.');
    if (labels.some(label => !/^[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?$/.test(label))) return this.Unknown;
    const numericHost = /^[0-9.]+$/.test(host);
    if (numericHost ? !/^(?:[0-9]+\.){3}[0-9]+$/.test(host) : !/^[A-Za-z]/.test(labels[labels.length - 1])) return this.Unknown;
    try {
      const url = new URL(value);
      return url.hostname === host.toLowerCase() && !url.username && !url.password ? new LegacyPhotoReference(value) : this.Unknown;
    } catch { return this.Unknown; }
  }
}
