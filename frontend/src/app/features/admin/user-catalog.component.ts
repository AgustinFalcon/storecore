import { UserSession } from '../../core/auth/user-session';
import { AsyncPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, ViewChild, effect, signal, HostListener, OnDestroy } from '@angular/core';
import { ProductDetail } from '../../domain/catalog/product-detail.entity';
import { CatalogDiscardDialogComponent } from './catalog-discard-dialog.component';
import { CatalogDiscardDecision } from './catalog-discard-decision';
import { AdminCatalogStore } from './admin-catalog.store';
import { UserCatalogViewComponent } from './user-catalog.view';
import { AdminProductOptionsComponent } from './admin-product-options.component';

@Component({
  selector: 'sc-user-catalog',
  imports: [AsyncPipe, UserCatalogViewComponent, AdminProductOptionsComponent, CatalogDiscardDialogComponent],
  providers: [AdminCatalogStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (store.state$ | async; as state) {
      <sc-user-catalog-view
        [state]="state"
        (draftChange)="store.setDraft($event)"
        (createProduct)="createProduct()"
        (editProduct)="editProduct($event)"
        (editOptions)="openOptions($event)"
        (editError)="store.setEditError($event)"
        (brandDraftChange)="store.setBrandDraft($event)"
        (categoryDraftChange)="store.setCategoryDraft($event)"
        (saveProduct)="store.persist()"
        (saveBrand)="store.persistBrand()"
        (saveCategory)="store.persistCategory()"
        (retry)="reload()"
        (pageChange)="store.goToPage($event)"
        (queryChange)="store.setQuery($event)"
        (searchSubmit)="store.load()"
      />
      @if (optionsSku(); as sku) { <sc-admin-product-options [sku]="sku" (verifiedSnapshot)="store.syncOptionSnapshot($event)" /> }
    }
    <sc-catalog-discard-dialog />
  `,
})
export class UserCatalogComponent implements OnDestroy {
  @ViewChild(CatalogDiscardDialogComponent) private discardDialog?: CatalogDiscardDialogComponent;
  private actorRevision = 0;
  private destroyed = false;
  @ViewChild(AdminProductOptionsComponent) private optionsEditor?: AdminProductOptionsComponent;
  readonly optionsSku = signal('');
  constructor(readonly store: AdminCatalogStore, private readonly session: UserSession) {
    effect(() => {
      if (this.synchronizeActor()) this.reload();
    });
  }

  private synchronizeActor(): boolean {
    const changed = this.store.setActor(this.session.authenticated() ? this.session.principal() : null);
    if (changed) {
      this.actorRevision++;
      this.optionsSku.set('');
      this.discardDialog?.finish(CatalogDiscardDecision.Continue);
    }
    return changed;
  }

  private async approveReplacement(allDrafts = false): Promise<boolean> {
    const changed = this.synchronizeActor();
    if (this.destroyed) return false;
    if (changed) return allDrafts;
    if (this.store.snapshot.loading) return false;
    if (!(allDrafts ? this.store.unsaved : this.store.productDirty)) return true;
    const revision = this.actorRevision;
    const decision = await this.discardDialog?.ask();
    this.synchronizeActor();
    return !this.destroyed && revision === this.actorRevision && !this.store.snapshot.loading && decision === CatalogDiscardDecision.Discard;
  }
  async createProduct(): Promise<void> {
    const revision = this.actorRevision;
    if (await this.approveReplacement() && !this.synchronizeActor() && revision === this.actorRevision && !this.destroyed) this.store.beginCreate();
  }
  async editProduct(product: ProductDetail): Promise<void> {
    const revision = this.actorRevision;
    if (await this.approveReplacement() && !this.synchronizeActor() && revision === this.actorRevision && !this.destroyed) this.store.beginEdit(product);
  }
  canDeactivate(): Promise<boolean> { return this.approveReplacement(true); }
  @HostListener('window:beforeunload', ['$event'])
  beforeUnload(event: BeforeUnloadEvent): void {
    this.synchronizeActor();
    if (this.store.unsaved || this.store.snapshot.loading) { event.preventDefault(); event.returnValue = ''; }
  }
  ngOnDestroy(): void {
    this.destroyed = true;
    this.discardDialog?.finish(CatalogDiscardDecision.Continue);
  }

  reload(): void {
    this.store.load();
    this.store.loadFacets();
  }
  openOptions(sku: string): void {
    if (this.optionsSku() === sku && this.optionsEditor) this.optionsEditor.open(sku);
    else this.optionsSku.set(sku);
  }
}
