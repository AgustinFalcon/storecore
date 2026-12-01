import { ProductGallery, ProductGalleryState } from './product-gallery';

describe('general product gallery authority', () => {
  const media = [
    { id: 'back', url: 'https://images.test/back.jpg', sortOrder: 2, primary: false },
    { id: 'front', url: 'https://images.test/front.jpg', sortOrder: 1, primary: true },
    { id: 'side', url: 'https://images.test/side.jpg', sortOrder: 0, primary: false },
  ];
  it('honors cover independently of order and preserves only valid selection after reread', () => {
    const gallery = new ProductGallery(); gallery.update('A', 'Taladro', media, []);
    expect(gallery.photos.map(photo => photo.id)).toEqual(['side', 'front', 'back']);
    expect(gallery.active?.id).toBe('front');
    gallery.select('back'); gallery.update('A', 'Taladro', [...media], []);
    expect(gallery.active?.id).toBe('back');
    gallery.update('A', 'Taladro', media.slice(1), []);
    expect(gallery.active?.id).toBe('front');
    gallery.select('side'); gallery.update('B', 'Otro', media, []);
    expect(gallery.active?.id).toBe('front');
  });
  it('quarantines each broken image once and exposes retry without stale events crossing identity', () => {
    const gallery = new ProductGallery(); gallery.update('A', 'Taladro', media, []);
    for (const photo of media) gallery.fail(photo.id, photo.url);
    expect(gallery.state).toBe(ProductGalleryState.Failed);
    expect(gallery.active).toBeNull(); expect(gallery.photos).toHaveLength(0);
    gallery.retry(); expect(gallery.active?.id).toBe('front');
    gallery.update('A', 'Taladro', [{ ...media[1], url: 'https://images.test/replaced.jpg' }], []);
    gallery.fail('front', media[1].url);
    expect(gallery.state).toBe(ProductGalleryState.Ready);
  });
  it('deduplicates legacy URLs, navigates cyclically and renders an honest empty state', () => {
    const gallery = new ProductGallery(); gallery.update('A', 'Taladro', [], ['https://a.test/1.jpg', 'https://a.test/1.jpg', 'https://a.test/2.jpg']);
    expect(gallery.photos).toHaveLength(2);
    gallery.move(-1); expect(gallery.active?.url).toBe('https://a.test/2.jpg');
    gallery.update('A', 'Taladro', [], []);
    expect(gallery.state).toBe(ProductGalleryState.Empty);
    expect(ProductGalleryState.fromWire('FUTURE')).toBe(ProductGalleryState.Unknown);
  });
});
