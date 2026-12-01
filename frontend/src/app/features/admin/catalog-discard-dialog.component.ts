import { ChangeDetectionStrategy, Component, ElementRef, OnDestroy, ViewChild } from '@angular/core';
import { CatalogDiscardDecision } from './catalog-discard-decision';

@Component({
  selector: 'sc-catalog-discard-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<dialog #dialog aria-labelledby="catalog-discard-title" aria-describedby="catalog-discard-description" (cancel)="$event.preventDefault(); finish(decisions.Continue)" (close)="closed()">
    <h2 id="catalog-discard-title">Tenés cambios sin guardar</h2>
    <p id="catalog-discard-description">Si continuás, se perderán los cambios sin guardar. Podés seguir editando para conservarlos.</p>
    <div class="actions">
      <button #keep type="button" class="sc-btn sc-btn--primary" (click)="finish(decisions.Continue)">{{ decisions.Continue.label }}</button>
      <button type="button" class="sc-btn sc-btn--ghost" (click)="finish(decisions.Discard)">{{ decisions.Discard.label }}</button>
    </div>
  </dialog>`,
  styles: `dialog{box-sizing:border-box;width:min(32rem,calc(100vw - 2rem));max-height:calc(100dvh - 2rem);border:1px solid var(--sc-color-line);border-radius:1rem;padding:1.5rem;background:var(--sc-color-surface);color:var(--sc-color-ink)}dialog::backdrop{background:rgb(0 0 0/.45)}h2{margin-top:0}.actions{display:flex;flex-wrap:wrap;gap:.75rem}.actions button{min-height:44px}`,
})
export class CatalogDiscardDialogComponent implements OnDestroy {
  @ViewChild('dialog', { static: true }) private dialog!: ElementRef<HTMLDialogElement>;
  @ViewChild('keep', { static: true }) private keep!: ElementRef<HTMLButtonElement>;
  readonly decisions = CatalogDiscardDecision;
  private resolve: ((decision: CatalogDiscardDecision) => void) | null = null;
  private origin: HTMLElement | null = null;
  ask(): Promise<CatalogDiscardDecision> {
    if (this.resolve) return Promise.resolve(CatalogDiscardDecision.Continue);
    this.origin = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    return new Promise(resolve => {
      this.resolve = resolve;
      this.dialog.nativeElement.showModal();
      this.keep.nativeElement.focus();
    });
  }
  finish(decision: CatalogDiscardDecision): void {
    const resolve = this.resolve;
    if (!resolve) return;
    this.resolve = null;
    this.dialog.nativeElement.close();
    if (this.origin?.isConnected) this.origin.focus();
    this.origin = null;
    resolve(decision);
  }
  closed(): void { if (!this.dialog.nativeElement.open) this.finish(CatalogDiscardDecision.Continue); }
  ngOnDestroy(): void { this.finish(CatalogDiscardDecision.Continue); }
}
