import { TestBed } from '@angular/core/testing';
import { LegacyPhotoEditorComponent } from './legacy-photo-editor.component';

describe('legacy photo editor existing-array contract', () => {
  it('emits immutable order and removal changes without saving or uploading', () => {
    TestBed.configureTestingModule({ imports: [LegacyPhotoEditorComponent] });
    const fixture = TestBed.createComponent(LegacyPhotoEditorComponent);
    const original = Object.freeze(['https://images.test/front.jpg', 'https://images.test/back.jpg']);
    fixture.componentRef.setInput('images', original); fixture.detectChanges();
    const change = vi.fn(); fixture.componentInstance.imagesChange.subscribe(change);
    fixture.componentInstance.move(1, -1);
    expect(change).toHaveBeenLastCalledWith([original[1], original[0]]);
    fixture.componentInstance.remove(0);
    expect(change).toHaveBeenLastCalledWith([original[1]]);
    expect(original).toHaveLength(2);
    fixture.componentRef.setInput('disabled', true); fixture.detectChanges(); change.mockClear();
    fixture.componentInstance.add(); fixture.componentInstance.remove(0); fixture.componentInstance.move(1, -1);
    expect(change).not.toHaveBeenCalled();
  });
});
