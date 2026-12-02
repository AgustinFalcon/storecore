import { HttpBackend, HttpClient } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable, defer, finalize, map, shareReplay, takeUntil, timeout } from 'rxjs';
import { environment } from '../../../environments/environment';
import { AccessContext } from '../../domain/access/access-context';
import { AccessMutationFence } from './access-mutation-fence';
import { CSRF_HEADER } from './csrf';
import { UserSession } from './user-session';

/** One CSRF probe at a time for the current USER generation. */
@Injectable({ providedIn: 'root' })
export class UserCsrfRecovery {
  private pending: Observable<void> | null = null;

  constructor(private readonly backend: HttpBackend, private readonly fence: AccessMutationFence, private readonly session: UserSession) {}

  recover(): Observable<void> {
    if (this.pending) return this.pending;
    const generation = this.fence.snapshot(AccessContext.User);
    const http = new HttpClient(this.backend);
    this.pending = defer(() => http.get(`${environment.apiBaseUrl}/internal/auth/csrf`, { observe: 'response', withCredentials: true })).pipe(
      timeout({ first: 15_000 }),
      takeUntil(this.fence.cancellation(AccessContext.User)),
      map((response) => {
        const token = response.headers.get(CSRF_HEADER);
        if (!token || !this.fence.accepts(AccessContext.User, generation)) throw new Error('No se pudo renovar la sesión.');
        this.session.setCsrf(token);
      }),
      finalize(() => { this.pending = null; }),
      shareReplay({ bufferSize: 1, refCount: true }),
    );
    return this.pending;
  }
}
