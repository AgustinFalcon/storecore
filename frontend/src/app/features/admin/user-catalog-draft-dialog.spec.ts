import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { UserCatalogComponent } from './user-catalog.component';
import { AdminCatalogStore } from './admin-catalog.store';
import { CatalogDiscardDecision } from './catalog-discard-decision';
import { UserSession } from '../../core/auth/user-session';
import { UserRole } from '../../domain/user/user-role';
import { ManageAdminCatalogUseCase } from '../../domain/user/use-cases/manage-admin-catalog.usecase';
import { ListCatalogFacetsUseCase } from '../../domain/catalog/use-cases/list-catalog-facets.usecase';
import { mapAdminProductDetails } from '../../data/mappers/http-mappers';

describe('productive catalog discard dialog', () => {
  function setup() {
    const principal = signal({ id: 'one', roles: [UserRole.Admin] });
    const store = new AdminCatalogStore({ list: () => of(mapAdminProductDetails({ items: [], total: 0, page: 0, size: 50, truncated: false })) } as unknown as ManageAdminCatalogUseCase,
      { execute: () => of({ brands: [], categories: [] }) } as unknown as ListCatalogFacetsUseCase);
    TestBed.configureTestingModule({ imports: [UserCatalogComponent], providers: [{ provide: UserSession, useValue: { principal, authenticated: () => true } }] });
    TestBed.overrideComponent(UserCatalogComponent, { set: { providers: [{ provide: AdminCatalogStore, useValue: store }], template: '<sc-catalog-discard-dialog />' } });
    const fixture = TestBed.createComponent(UserCatalogComponent); fixture.detectChanges();
    const dialog = fixture.nativeElement.querySelector('dialog') as HTMLDialogElement;
    dialog.showModal = () => { dialog.open = true; };
    dialog.close = () => { dialog.open = false; };
    store.setDraft({ ...store.snapshot.draft, name: 'Trabajo sin guardar' });
    return { fixture, store, principal, dialog };
  }
  it('focuses continue, cancels with Escape, and requires explicit discard for New product', async () => {
    const { fixture, store, dialog } = setup();
    const first = fixture.componentInstance.createProduct();
    expect(dialog.open).toBe(true);
    expect(document.activeElement?.textContent).toContain('Continuar editando');
    dialog.dispatchEvent(new Event('cancel', { cancelable: true })); await first;
    expect(store.snapshot.draft.name).toBe('Trabajo sin guardar');
    const second = fixture.componentInstance.createProduct();
    (dialog.querySelectorAll('button')[1] as HTMLButtonElement).click(); await second;
    expect(store.snapshot.draft.name).toBe('');
    expect(store.productDirty).toBe(false);
    fixture.destroy(); store.ngOnDestroy();
  });
  it('cancels route departure and refresh; actor replacement closes an outstanding decision', async () => {
    const { fixture, store, principal, dialog } = setup();
    const unload = new Event('beforeunload', { cancelable: true }) as BeforeUnloadEvent;
    fixture.componentInstance.beforeUnload(unload); expect(unload.defaultPrevented).toBe(true);
    const leave = fixture.componentInstance.canDeactivate();
    principal.set({ id: 'two', roles: [UserRole.Admin] }); fixture.detectChanges();
    expect(await leave).toBe(false);
    expect(dialog.open).toBe(false);
    expect(store.snapshot.draft.name).toBe('');
    expect(store.productDirty).toBe(false);
    expect(await fixture.componentInstance.canDeactivate()).toBe(true);
    fixture.destroy(); store.ngOnDestroy();
  });
  it('does not replace the first pending intention with a second one and resolves on destroy', async () => {
    const { fixture, store } = setup();
    const first = fixture.componentInstance.canDeactivate();
    expect(await fixture.componentInstance.canDeactivate()).toBe(false);
    fixture.destroy(); expect(await first).toBe(false); store.ngOnDestroy();
  });
  it('allows fresh departure after authority changes without publishing an old draft', async () => {
    const { fixture, store, principal } = setup();
    principal.set({ id: 'two', roles: [UserRole.Admin] });
    expect(await fixture.componentInstance.canDeactivate()).toBe(true);
    expect(store.snapshot.draft.name).toBe('');
    fixture.destroy(); store.ngOnDestroy();
  });
  it('unfamiliar dialog decisions never authorize discard', () => {
    expect(CatalogDiscardDecision.fromWire('future')).toBe(CatalogDiscardDecision.Unknown);
    expect(CatalogDiscardDecision.Unknown.permitsDiscard).toBe(false);
    expect(CatalogDiscardDecision.fromWire(CatalogDiscardDecision.Discard.wire).permitsDiscard).toBe(true);
  });
});
