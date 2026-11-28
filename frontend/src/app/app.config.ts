import { CUSTOMER_LOYALTY_REPOSITORY } from './core/tokens/customer-loyalty.tokens';
import { CustomerLoyaltyHttpRepository } from './data/loyalty/customer-loyalty-http.repository';
import { BRANDING_REPOSITORY } from './core/tokens/branding.tokens';
import { BrandingHttpRepository } from './data/branding/branding-http.repository';
import { USE_CASE_PROVIDERS } from './core/providers/use-case.providers';
import { INVENTORY_ADJUSTMENT_REPOSITORY } from './core/tokens/inventory-adjustment.tokens';
import { InventoryAdjustmentHttpRepository } from './data/user/inventory-adjustment-http.repository';
import { CONTENT_REPOSITORY } from './core/tokens/content.tokens';
import { ContentHttpRepository } from './data/content/content-http.repository';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { authInterceptor } from './core/auth/auth.interceptor';
import { ApplicationConfig, inject } from '@angular/core';
import { SurfaceTarget } from './domain/navigation/surface-identity';
import { provideSurfaceIdentity } from './features/navigation/surface-host';
import { AccessCoordinator } from './core/auth/access-coordinator';
import { AccessContext } from './domain/access/access-context';
import { CustomerSession } from './core/auth/customer-session';
import { UserSession } from './core/auth/user-session';
import { provideRouter } from '@angular/router';
import { routes } from './app.routes';
import { CART_REPOSITORY } from './core/tokens/cart.tokens';
import { CATALOG_REPOSITORY } from './core/tokens/catalog.tokens';
import { CUSTOMER_REPOSITORY } from './core/tokens/customer.tokens';
import { HEALTH_REPOSITORY } from './core/tokens/health.tokens';
import { FAVORITE_REPOSITORY } from './core/tokens/favorite.tokens';
import { ORDER_REPOSITORY } from './core/tokens/order.tokens';
import { OFFER_REPOSITORY } from './core/tokens/offer.tokens';
import { CUSTOMER_ADMIN_REPOSITORY } from './core/tokens/customer-admin.tokens';
import { OVERVIEW_REPOSITORY } from './core/tokens/overview.tokens';
import { USER_REPOSITORY } from './core/tokens/user.tokens';
import { ACCESS_REPOSITORY } from './core/tokens/access.tokens';
import { AccessHttpRepository } from './data/access/access-http.repository';
import { RecoveryHttpRepository } from './data/access/recovery-http.repository';
import { RECOVERY_REPOSITORY } from './core/tokens/recovery.tokens';
import { EMAIL_VERIFICATION_REPOSITORY } from './core/tokens/email-verification.tokens';
import { EmailVerificationHttpRepository } from './data/access/email-verification-http.repository';
import { CartHttpRepository } from './data/cart/cart-http.repository';
import { CatalogHttpRepository } from './data/catalog/catalog-http.repository';
import { CustomerHttpRepository } from './data/customer/customer-http.repository';
import { HealthHttpRepository } from './data/health/health-http.repository';
import { FavoriteHttpRepository } from './data/favorite/favorite-http.repository';
import { OrderHttpRepository } from './data/order/order-http.repository';
import { ReturnDispositionHttpRepository } from './data/order/return-disposition-http.repository';
import { RETURN_DISPOSITION_REPOSITORY } from './core/tokens/return-disposition.tokens';
import { OfferHttpRepository } from './data/offer/offer-http.repository';
import { CustomerAdminHttpRepository } from './data/customer-admin/customer-admin-http.repository';
import { OverviewHttpRepository } from './data/overview/overview-http.repository';
import { UserHttpRepository } from './data/user/user-http.repository';
import { ProductOptionsHttpRepository } from './data/catalog/product-options-http.repository';
import { PRODUCT_OPTIONS_REPOSITORY } from './core/tokens/product-options.tokens';
import { CHANNEL_REPORT_REPOSITORY } from './core/tokens/reporting.tokens';
import { ChannelReportHttpRepository } from './data/reporting/report-http.repository';

export const appConfig: ApplicationConfig = {
  providers: [
    ...provideSurfaceIdentity(SurfaceTarget.Real, () => {
      const access = inject(AccessCoordinator);
      const customer = inject(CustomerSession);
      const user = inject(UserSession);
      return () => {
        const context = access.state().activeContext;
        if (context === AccessContext.Customer) return `customer:${customer.actorIdentity() ?? 'unavailable'}`;
        if (context === AccessContext.User) return `user:${user.principal()?.id ?? 'unavailable'}`;
        return 'public';
      };
    }),
    provideHttpClient(withInterceptors([authInterceptor])),
    provideRouter(routes),
    { provide: HEALTH_REPOSITORY, useClass: HealthHttpRepository },
    { provide: FAVORITE_REPOSITORY, useClass: FavoriteHttpRepository },
    { provide: CATALOG_REPOSITORY, useClass: CatalogHttpRepository },
    { provide: CONTENT_REPOSITORY, useClass: ContentHttpRepository },
    { provide: CUSTOMER_REPOSITORY, useClass: CustomerHttpRepository },
    { provide: CUSTOMER_LOYALTY_REPOSITORY, useClass: CustomerLoyaltyHttpRepository },
    { provide: CART_REPOSITORY, useClass: CartHttpRepository },
    { provide: ORDER_REPOSITORY, useClass: OrderHttpRepository },
    { provide: RETURN_DISPOSITION_REPOSITORY, useClass: ReturnDispositionHttpRepository },
    { provide: OFFER_REPOSITORY, useClass: OfferHttpRepository },
    { provide: CUSTOMER_ADMIN_REPOSITORY, useClass: CustomerAdminHttpRepository },
    { provide: OVERVIEW_REPOSITORY, useClass: OverviewHttpRepository },
    { provide: USER_REPOSITORY, useClass: UserHttpRepository },
    { provide: PRODUCT_OPTIONS_REPOSITORY, useClass: ProductOptionsHttpRepository },
    { provide: INVENTORY_ADJUSTMENT_REPOSITORY, useClass: InventoryAdjustmentHttpRepository },
    { provide: ACCESS_REPOSITORY, useClass: AccessHttpRepository },
    { provide: RECOVERY_REPOSITORY, useClass: RecoveryHttpRepository },
    { provide: EMAIL_VERIFICATION_REPOSITORY, useClass: EmailVerificationHttpRepository },
    { provide: BRANDING_REPOSITORY, useClass: BrandingHttpRepository },
    { provide: CHANNEL_REPORT_REPOSITORY, useClass: ChannelReportHttpRepository },
    ...USE_CASE_PROVIDERS,
  ],
};
