import { ProductMedia } from './product-detail.entity';

export class ProductGalleryState {
  private constructor(readonly wire: string, readonly label: string) {}
  static readonly Ready = new ProductGalleryState('READY', 'Fotos del producto');
  static readonly Empty = new ProductGalleryState('EMPTY', 'Este producto todavía no tiene fotografías.');
  static readonly Failed = new ProductGalleryState('FAILED', 'No pudimos cargar las fotografías.');
  static readonly Unknown = new ProductGalleryState('UNKNOWN', 'Fotografías no disponibles.');
  static fromWire(raw: unknown): ProductGalleryState {
    return [this.Ready, this.Empty, this.Failed].find(state => state.wire === raw) ?? this.Unknown;
  }
}
export interface GalleryPhoto {
  readonly id: string;
  readonly url: string;
  readonly alt: string;
  readonly primary: boolean;
  readonly owner: string;
}

/** General-photo selection is independent of commerce variant selection. */
export class ProductGallery {
  private owner = '';
  private all: readonly GalleryPhoto[] = [];
  private selected = '';
  private readonly failed = new Map<string, string>();
  get photos(): readonly GalleryPhoto[] { return this.all.filter(photo => this.failed.get(photo.id) !== photo.url); }
  get active(): GalleryPhoto | null { return this.photos.find(photo => photo.id === this.selected) ?? null; }
  get state(): ProductGalleryState { return this.photos.length ? ProductGalleryState.Ready : this.all.length ? ProductGalleryState.Failed : ProductGalleryState.Empty; }
  get position(): number { return this.photos.findIndex(photo => photo.id === this.selected) + 1; }

  update(owner: string, name: string, media: readonly ProductMedia[], legacy: readonly string[]): void {
    const previous = this.active;
    const changed = owner !== this.owner;
    if (changed) { this.failed.clear(); this.selected = ''; }
    this.owner = owner;
    const sources = media.length ? [...media].sort((left, right) => left.sortOrder - right.sortOrder || left.id.localeCompare(right.id))
      : legacy.map((url, index) => ({ id: `legacy:${url}`, url, sortOrder: index, primary: index === 0 }));
    const ids = new Set<string>();
    const urls = new Set<string>();
    this.all = sources.filter(photo => {
      if (!photo.id || !photo.url.trim() || ids.has(photo.id) || urls.has(photo.url)) return false;
      ids.add(photo.id); urls.add(photo.url); return true;
    }).map((photo, index) => ({ id: photo.id, url: photo.url, primary: photo.primary, owner,
      alt: `${name || 'Producto'} · foto ${index + 1}` }));
    for (const [id, url] of this.failed) if (!this.all.some(photo => photo.id === id && photo.url === url)) this.failed.delete(id);
    if (!changed && previous && this.photos.some(photo => photo.id === previous.id && photo.url === previous.url)) this.selected = previous.id;
    else this.selectCover();
  }
  select(id: string): void { if (this.photos.some(photo => photo.id === id)) this.selected = id; }
  move(delta: number): void {
    const photos = this.photos;
    if (photos.length) this.selected = photos[((this.position - 1 + delta) % photos.length + photos.length) % photos.length].id;
  }
  fail(id: string, url: string, owner = this.owner): void {
    if (owner !== this.owner || !this.all.some(photo => photo.id === id && photo.url === url)) return;
    this.failed.set(id, url);
    if (!this.active) this.selectCover();
  }
  retry(): void { this.failed.clear(); this.selectCover(); }
  private selectCover(): void { this.selected = (this.photos.find(photo => photo.primary) ?? this.photos[0])?.id ?? ''; }
}
