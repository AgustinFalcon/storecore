import { of, Subject } from 'rxjs';
import { AdminCatalogStore } from './admin-catalog.store';
import { ManageAdminCatalogUseCase } from '../../domain/user/use-cases/manage-admin-catalog.usecase';
import { ListCatalogFacetsUseCase } from '../../domain/catalog/use-cases/list-catalog-facets.usecase';
import { UserRole } from '../../domain/user/user-role';

describe('productive catalog unsaved draft lifecycle', () => {
  function setup() {
    const save = new Subject<never>();
    const store = new AdminCatalogStore({ save: () => save, list: () => of([]) } as unknown as ManageAdminCatalogUseCase, {} as ListCatalogFacetsUseCase);
    store.setActor({ id: 'one', roles: [UserRole.Admin] });
    return { store, save };
  }
  it('tracks edits, preserves failed saves and clears only on explicit replacement or actor change', () => {
    const { store, save } = setup();
    expect(store.productDirty).toBe(false);
    const draft = store.snapshot.draft;
    store.setDraft({ ...draft, sku: 'A', name: 'Unsaved', variants: [{ ...draft.variants[0], sku: 'A', name: 'Variant' }] });
    expect(store.productDirty).toBe(true);
    store.persist();
    save.error(new Error('Save failed'));
    expect(store.snapshot.draft.name).toBe('Unsaved');
    expect(store.productDirty).toBe(true);
    store.setActor({ id: 'two', roles: [UserRole.Operator] });
    expect(store.snapshot.draft.name).toBe('');
    expect(store.productDirty).toBe(false);
    store.setDraft({ ...store.snapshot.draft, name: 'Different actor' });
    store.beginCreate();
    expect(store.productDirty).toBe(false);
    store.ngOnDestroy();
  });
});
