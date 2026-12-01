import { LegacyPhotoReference } from './legacy-photo-reference';
describe('legacy image input boundary', () => {
  it('accepts HTTPS and existing application assets, without accepting arbitrary relative or executable URLs', () => {
    expect(LegacyPhotoReference.fromWire(' https://images.test/photo.jpg ').value).toBe('https://images.test/photo.jpg');
    expect(LegacyPhotoReference.fromWire('/assets/showcase/photo.jpg').valid).toBe(true);
    for (const value of ['', 'http://images.test/a.jpg', 'javascript:alert(1)', '/assets/../secret.jpg', '//images.test/a.jpg', '/api/secret', '/assets/a.jpg?token=x', 'https://user:pass@images.test/a.jpg']) {
      expect(LegacyPhotoReference.fromWire(value)).toBe(LegacyPhotoReference.Unknown);
    }
  });
});
