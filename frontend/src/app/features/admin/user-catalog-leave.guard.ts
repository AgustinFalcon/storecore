import { CanDeactivateFn } from '@angular/router';
interface CatalogLeaveTarget { canDeactivate(): Promise<boolean>; }
export const userCatalogLeaveGuard: CanDeactivateFn<CatalogLeaveTarget> = component => component.canDeactivate();
