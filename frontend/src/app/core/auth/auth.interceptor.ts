import { HttpBackend, HttpClient, HttpErrorResponse, HttpInterceptorFn, HttpResponse } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, takeUntil, tap, throwError } from 'rxjs';
import { environment } from '../../../environments/environment';
import { requestPath } from '../api/request-path';
import { CSRF_HEADER } from './csrf';
import { CustomerSession } from './customer-session';
import { UserSession } from './user-session';
import { AccessContext } from '../../domain/access/access-context';
import { AccessMutationFence } from './access-mutation-fence';
import { UserCsrfRecovery } from './user-csrf-recovery';

function isMutation(method: string): boolean {
  return method === 'POST' || method === 'PUT' || method === 'PATCH' || method === 'DELETE';
}

function isCustomerPublicAuth(path: string): boolean {
  return path.endsWith('/customer/auth/login') || path.endsWith('/customer/auth/register');
}

function isInternalPublicAuth(path: string): boolean {
  return path.endsWith('/internal/auth/login');
}

function isCsrfProbe(path: string): boolean {
  return path.endsWith('/customer/auth/csrf') || path.endsWith('/internal/auth/csrf');
}

function errorCodeOf(err: HttpErrorResponse): string {
  const body = err.error as { errorCode?: string } | null;
  return body?.errorCode ?? '';
}

function refreshCsrf(
  backend: HttpBackend,
  url: string,
  context: AccessContext,
  fence: AccessMutationFence,
  apply: (token: string) => void,
): void {
  const http = new HttpClient(backend);
  const generation = fence.snapshot(context);
  http.get(url, { observe: 'response', withCredentials: true }).pipe(takeUntil(fence.cancellation(context))).subscribe({
    next: (res) => {
      const token = res.headers.get(CSRF_HEADER);
      if (token && fence.accepts(context, generation)) {
        apply(token);
      }
    },
    error: () => undefined,
  });
}

export const authInterceptor: HttpInterceptorFn = (req, next) => {
  const customer = inject(CustomerSession);
  const user = inject(UserSession);
  const backend = inject(HttpBackend);
  const fence = inject(AccessMutationFence);
  const userRecovery = inject(UserCsrfRecovery);
  const path = requestPath(req.url);
  // Recovery is public and uses its own origin/token boundary, never session CSRF.
  if (/\/(?:customer|internal)\/auth\/recovery\/(?:requests|inspect|complete)$/.test(path)) {
    return next(req.clone({ withCredentials: true }));
  }
  const context = path.includes('/customer/') ? AccessContext.Customer
    : path.includes('/internal/') || path.includes('/user/') ? AccessContext.User : AccessContext.Unknown;
  const generation = context.isKnown ? fence.snapshot(context) : -1;
  // Legacy credential endpoints share the same revoke barrier as unified auth.
  if (isMutation(req.method) && (isCustomerPublicAuth(path) || isInternalPublicAuth(path))
    && !fence.permitsAuthentication(context)) {
    return throwError(() => new HttpErrorResponse({ status: 409, statusText: 'Session revocation pending' }));
  }

  let outgoing = req.clone({ withCredentials: true });
  if (isMutation(outgoing.method) && !isCustomerPublicAuth(path) && !isInternalPublicAuth(path)) {
    if (path.includes('/customer/') && customer.csrf()) {
      outgoing = outgoing.clone({ setHeaders: { [CSRF_HEADER]: customer.csrf() } });
    } else if ((path.includes('/internal/') || path.includes('/user/')) && user.csrf()) {
      outgoing = outgoing.clone({ setHeaders: { [CSRF_HEADER]: user.csrf() } });
    }
  }

  return next(outgoing).pipe(
    tap((event) => {
      if (!(event instanceof HttpResponse)) {
        return;
      }
      const csrf = event.headers.get(CSRF_HEADER);
      if (!csrf) {
        return;
      }
      if (context === AccessContext.Customer && fence.accepts(context, generation)) {
        customer.setCsrf(csrf);
      }
      if (context === AccessContext.User && fence.accepts(context, generation)) {
        user.setCsrf(csrf);
      }
    }),
    catchError((err: unknown) => {
      if (err instanceof HttpErrorResponse) {
        // Only committed mutation contracts rotate CSRF on business rejection.
        const notificationCommand = req.method === 'POST' && (/^\/api\/v1\/user\/notifications\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\/commands$/.test(path)
          || path === '/api/v1/user/notifications/email-preferences/commands');
        const calendarCommand = req.method === 'POST' && (path === '/api/v1/user/commercial-calendar/events'
          || /^\/api\/v1\/user\/commercial-calendar\/events\/(?!00000000-0000-0000-0000-000000000000)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\/(?:commands|preflights)$/.test(path));
        const customerLoyaltyCommand = req.method === 'POST' && (path === '/api/v1/customer/loyalty/reservations'
          || /^\/api\/v1\/customer\/loyalty\/reservations\/(?!00000000-0000-0000-0000-000000000000)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\/commands$/.test(path));
        const profileVariant = req.method === 'POST' ? /^\/api\/v1\/user\/catalog\/variants\/([1-9][0-9]{0,18})\/loyalty-price-profiles$/.exec(path)?.[1] : undefined;
        const profileCommand = profileVariant !== undefined && BigInt(profileVariant) <= 9223372036854775807n;
        if (err.status === 409 && customerLoyaltyCommand && context === AccessContext.Customer && fence.accepts(context, generation)) {
          const token = err.headers.get(CSRF_HEADER);
          if (token) customer.setCsrf(token);
        }
        if (((err.status === 409 || err.status === 422) && path.includes('/user/inventory/') && path.endsWith('/adjustments') || err.status === 409 && (notificationCommand || calendarCommand || profileCommand))
          && context === AccessContext.User && fence.accepts(context, generation)) {
          const token = err.headers.get(CSRF_HEADER);
          if (token) user.setCsrf(token);
        }
        if (err.status === 401 && context.isKnown && fence.accepts(context, generation)) {
          if (context === AccessContext.Customer) {
            customer.clear();
          }
          if (context === AccessContext.User) {
            user.clear();
          }
        }
        if (err.status === 403 && errorCodeOf(err) === 'CSRF_INVALID' && !isCsrfProbe(path)
          && context.isKnown && fence.accepts(context, generation)) {
          if (context === AccessContext.Customer) {
            customer.setCsrf('');
            refreshCsrf(backend, `${environment.apiBaseUrl}/customer/auth/csrf`, AccessContext.Customer, fence, (token) => customer.setCsrf(token));
          } else if (context === AccessContext.User) {
            user.setCsrf('');
            userRecovery.recover().subscribe({ error: () => undefined });
          }
        }
      }
      return throwError(() => err);
    }),
  );
};
