import { ChangeDetectionStrategy, Component, Input, OnChanges } from '@angular/core';
import { ProductMedia } from '../domain/catalog/product-detail.entity';
import { ProductGallery, ProductGalleryState } from '../domain/catalog/product-gallery';

@Component({
  selector: 'sc-product-gallery', changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<section class="gallery" aria-label="Fotografías del producto">
    @for (photo of gallery.photos; track photo.id + photo.url) {
      @if (photo.id === gallery.active?.id) {
        <figure class="sc-zoom"><img [src]="photo.url" [alt]="photo.alt" (error)="gallery.fail(photo.id, photo.url, photo.owner)" /></figure>
      }
    }
    @if (gallery.active) {
      <div class="gallery__navigation">
        @if (gallery.photos.length > 1) { <button type="button" class="sc-btn sc-btn--ghost" aria-label="Foto anterior" (click)="gallery.move(-1)">←</button> }
        <p role="status" aria-live="polite">Foto {{ gallery.position }} de {{ gallery.photos.length }}</p>
        @if (gallery.photos.length > 1) { <button type="button" class="sc-btn sc-btn--ghost" aria-label="Foto siguiente" (click)="gallery.move(1)">→</button> }
      </div>
      @if (gallery.photos.length > 1) {
        <ul class="gallery__thumbnails" aria-label="Elegir fotografía">
          @for (photo of gallery.photos; track photo.id + photo.url; let index = $index) {
            <li><button type="button" [attr.aria-label]="'Ver foto ' + (index + 1) + ' de ' + name" [attr.aria-pressed]="photo.id === gallery.active.id" (click)="gallery.select(photo.id)">
              <img [src]="photo.url" alt="" loading="lazy" />
            </button></li>
          }
        </ul>
      }
    } @else {
      <div class="gallery__empty" role="status"><span aria-hidden="true">▧</span><p>{{ gallery.state.label }}</p>
        @if (gallery.state === failed) { <button type="button" class="sc-btn sc-btn--ghost" (click)="gallery.retry()">Reintentar fotografías</button> }
      </div>
    }
  </section>`,
  styles: `:host{display:block;min-width:0}.gallery{min-width:0}.sc-zoom{margin:0;aspect-ratio:1;display:grid;place-items:center;border:1px solid var(--sc-color-line);border-radius:1rem;overflow:hidden;background:var(--sc-color-surface)}.sc-zoom img{width:100%;height:100%;object-fit:contain}.gallery__navigation{display:flex;justify-content:center;align-items:center;gap:1rem}.gallery__navigation button{min-width:44px;min-height:44px}.gallery__thumbnails{list-style:none;display:flex;gap:.5rem;margin:.25rem 0;padding:.3rem;overflow-x:auto;max-width:100%;box-sizing:border-box}.gallery__thumbnails li{flex:0 0 72px}.gallery__thumbnails button{width:72px;height:72px;padding:.25rem;border:2px solid var(--sc-color-line);border-radius:.5rem;background:var(--sc-color-surface);cursor:pointer}.gallery__thumbnails button[aria-pressed=true]{border-color:var(--sc-color-accent,#2563eb)}button:focus-visible{outline:3px solid var(--sc-color-focus,#2563eb);outline-offset:2px}.gallery__thumbnails img{width:100%;height:100%;object-fit:contain}.gallery__empty{min-height:16rem;display:flex;flex-direction:column;align-items:center;justify-content:center;text-align:center;padding:1rem;border:1px dashed var(--sc-color-line);border-radius:1rem}.gallery__empty span{font-size:3rem}`,
})
export class ProductGalleryComponent implements OnChanges {
  @Input() owner = '';
  @Input() name = '';
  @Input() media: readonly ProductMedia[] = [];
  @Input() images: readonly string[] = [];
  readonly gallery = new ProductGallery();
  readonly failed = ProductGalleryState.Failed;
  ngOnChanges(): void { this.gallery.update(this.owner, this.name, this.media, this.images); }
}
