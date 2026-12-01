import { afterNextRender, ChangeDetectionStrategy, Component, ElementRef, EventEmitter, inject, Injector, Input, Output } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ProductGalleryComponent } from '../../shared/product-gallery.component';
import { LegacyPhotoReference } from '../../domain/catalog/legacy-photo-reference';

@Component({
  selector: 'sc-legacy-photo-editor', imports: [FormsModule, ProductGalleryComponent], changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<section class="photo-editor" aria-labelledby="legacy-photos-title">
    <h3 id="legacy-photos-title">Fotos del producto</h3>
    <p id="legacy-photos-help">Agregá enlaces HTTPS de fotos ya publicadas o rutas de imágenes de esta tienda. La primera foto será la portada. Los cambios se publican al guardar el producto.</p>
    <p class="photo-editor__note">La carga de archivos desde tu dispositivo y las fotos por variante todavía no están disponibles.</p>
    <fieldset [disabled]="disabled"><legend class="sr-only">Orden y enlaces de las fotos</legend>
      @for (url of images; track $index; let index = $index) {
        <div class="photo-editor__row">
          <label [for]="'legacy-photo-' + index">{{ index === 0 ? 'Foto 1 · portada' : 'Foto ' + (index + 1) }}
            <input [id]="'legacy-photo-' + index" [name]="'legacy-photo-' + index" type="text" [ngModelOptions]="{ standalone: true }" [ngModel]="url" (ngModelChange)="replace(index, $event)" [attr.aria-invalid]="valid(url) ? null : true" [attr.aria-describedby]="valid(url) ? 'legacy-photos-help' : 'legacy-photo-error-' + index" placeholder="https://…" />
          </label>
          @if (!valid(url)) { <p [id]="'legacy-photo-error-' + index">Completá un enlace HTTPS sin credenciales o una ruta /assets/ de la tienda; también podés quitar esta fila.</p> }
          <div class="photo-editor__actions">
            <button type="button" class="sc-btn sc-btn--ghost" [disabled]="disabled || index === 0" [attr.aria-label]="'Mover foto ' + (index + 1) + ' antes'" (click)="move(index, -1)">← Antes</button>
            <button type="button" class="sc-btn sc-btn--ghost" [disabled]="disabled || index === images.length - 1" [attr.aria-label]="'Mover foto ' + (index + 1) + ' después'" (click)="move(index, 1)">Después →</button>
            <button type="button" class="sc-btn sc-btn--ghost" [attr.aria-label]="'Quitar foto ' + (index + 1)" (click)="remove(index)">Quitar</button>
          </div>
        </div>
      } @empty { <p role="status">Agregá una foto para presentar este producto.</p> }
      <button data-add-photo type="button" class="sc-btn sc-btn--ghost" (click)="add()">Agregar foto por enlace</button>
    </fieldset>
    @if (preview.length) { <details class="photo-editor__preview"><summary>Vista previa de la galería</summary><sc-product-gallery [owner]="previewIdentity" [name]="name || 'Producto'" [images]="preview" /></details> }
  </section>`,
  styles: `:host{display:block;min-width:0}.photo-editor{min-width:0}.photo-editor fieldset{margin:0;border:0;padding:0;min-width:0}.photo-editor__row{padding:1rem 0;border-bottom:1px solid var(--sc-color-line);display:grid;gap:.5rem}.photo-editor__row label{display:grid;gap:.4rem;min-width:0}.photo-editor__row input{width:100%;min-width:0;box-sizing:border-box;min-height:44px}.photo-editor__actions{display:flex;flex-wrap:wrap;gap:.5rem}.photo-editor button{min-height:44px}.photo-editor__note{font-size:.9rem}.photo-editor__preview{max-width:32rem;margin-top:1rem}.photo-editor__preview summary{cursor:pointer;min-height:44px;display:list-item;padding:.5rem;box-sizing:border-box}.photo-editor [data-add-photo]{margin-top:1rem}`,
})
export class LegacyPhotoEditorComponent {
  @Input() images: readonly string[] = [];
  @Input() owner = '';
  @Input() name = '';
  @Input() disabled = false;
  @Output() readonly imagesChange = new EventEmitter<readonly string[]>();
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);
  valid(raw: unknown): boolean { return LegacyPhotoReference.fromWire(raw).valid; }
  get preview(): readonly string[] { return this.images.map(url => LegacyPhotoReference.fromWire(url).value).filter((url): url is string => url !== null); }
  get previewIdentity(): string { return JSON.stringify([this.owner, this.preview]); }
  replace(index: number, value: string): void {
    if (!this.disabled && index >= 0 && index < this.images.length) this.imagesChange.emit(this.images.map((url, current) => current === index ? value : url));
  }
  add(): void { if (!this.disabled) { const index = this.images.length; this.imagesChange.emit([...this.images, '']); this.focus(index); } }
  remove(index: number): void {
    if (this.disabled || index < 0 || index >= this.images.length) return;
    this.imagesChange.emit(this.images.filter((_, current) => current !== index)); this.focus(Math.min(index, this.images.length - 2));
  }
  move(index: number, delta: number): void {
    const target = index + delta;
    if (this.disabled || index < 0 || index >= this.images.length || target < 0 || target >= this.images.length) return;
    const images = [...this.images]; [images[index], images[target]] = [images[target], images[index]];
    this.imagesChange.emit(images); this.focus(target);
  }
  private focus(index: number): void {
    afterNextRender(() => {
      const target = index >= 0 ? this.host.nativeElement.querySelector<HTMLElement>(`#legacy-photo-${index}`) : null;
      (target ?? this.host.nativeElement.querySelector<HTMLElement>('[data-add-photo]'))?.focus();
    }, { injector: this.injector });
  }
}
