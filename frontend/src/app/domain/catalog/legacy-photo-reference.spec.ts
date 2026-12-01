import { LegacyPhotoReference } from './legacy-photo-reference';
describe('legacy image input boundary', () => {
  it('rejects WHATWG URLs that Java URI cannot persist unchanged', () => {
    for (const value of ['https://images.test/photo[1].jpg', 'https://images.test/a%zz.jpg', 'https://imágenes.test/photo.jpg', 'https://bad_host.test/photo.jpg', 'https://123.456.789.999/photo.jpg', 'https://images.test/photo.jpg#one#two']) {
      expect(LegacyPhotoReference.fromWire(value), value).toBe(LegacyPhotoReference.Unknown);
    }
    for (const value of ['https://images.test/photo%5B1%5D.jpg', 'https://images.test/a%25zz.jpg', 'https://xn--imgenes-dwa.test/photo.jpg']) {
      expect(LegacyPhotoReference.fromWire(value).value).toBe(value);
    }
  });
  it('accepts HTTPS and existing application assets, without accepting arbitrary relative or executable URLs', () => {
    const signed = 'https://cdn.images.test:443/photo%20one.jpg?X-Amz-Credential=demo%2F20261201&X-Amz-Signature=ab12&token=a+b/c==#preview';
    expect(LegacyPhotoReference.fromWire(signed).value).toBe(signed);
    expect(LegacyPhotoReference.fromWire(' https://images.test/photo.jpg ').value).toBe('https://images.test/photo.jpg');
    expect(LegacyPhotoReference.fromWire('/assets/showcase/photo.jpg').valid).toBe(true);
    for (const value of ['', 'http://images.test/a.jpg', 'javascript:alert(1)', '/assets/../secret.jpg', '//images.test/a.jpg', '/api/secret', '/assets/a.jpg?token=x', 'https://user:pass@images.test/a.jpg', 'https://images.test/a%', 'https://images.test/a%2']) {
      expect(LegacyPhotoReference.fromWire(value)).toBe(LegacyPhotoReference.Unknown);
    }
  });
});
