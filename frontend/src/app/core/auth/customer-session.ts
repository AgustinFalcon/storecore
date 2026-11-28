import { Injectable, computed, signal } from '@angular/core';
import { CustomerSessionPort } from '../../domain/customer/customer-session.port';
import { CustomerProfile, CustomerSessionResult } from '../../domain/customer/customer.entity';
import { BehaviorSubject } from 'rxjs';
import { AccessMutationFence } from './access-mutation-fence';
import { AccessContext } from '../../domain/access/access-context';

@Injectable({ providedIn: 'root' })
export class CustomerSession implements CustomerSessionPort {
  private readonly epochKey = 'sc:customer-auth-epoch:v1';
  readonly authenticationEpoch = signal(this.readEpoch());
  private readonly authenticationChanges = new BehaviorSubject(this.authenticationEpoch());
  readonly authenticationChanges$ = this.authenticationChanges.asObservable();
  constructor(private readonly fence: AccessMutationFence = new AccessMutationFence()) {}
  private readonly state = signal<{ authenticated: boolean; principal: CustomerProfile | CustomerSessionResult | null; csrf: string }>({ authenticated: false, principal: null, csrf: '' });
  readonly authenticated = computed(() => this.state().authenticated);
  readonly principal = computed(() => this.state().principal);
  private readonly actorChanges = new BehaviorSubject<string | null>(null);
  readonly actorChanges$ = this.actorChanges.asObservable();

  actorIdentity(): string | null {
    const principal = this.principal();
    return this.authenticated() && principal ? principal.id ?? principal.email : null;
  }

  private publishActor(): void {
    const actor = this.actorIdentity();
    if (actor !== this.actorChanges.value) this.actorChanges.next(actor);
  }

  markAuthenticated(principal?: CustomerProfile | CustomerSessionResult): void {
    this.invalidateChangedPrincipal(principal);
    this.state.update((state) => ({ ...state, authenticated: true, principal: principal ?? state.principal }));
    this.publishActor();
  }

  commit(principal: CustomerProfile, csrf: string): void {
    if (!csrf.trim()) throw new Error('CSRF requerido.');
    this.invalidateChangedPrincipal(principal);
    this.state.set({ authenticated: true, principal: { ...principal }, csrf: csrf.trim() });
    this.publishActor();
  }

  setCsrf(value: string): void {
    this.state.update((state) => ({ ...state, csrf: value.trim() }));
  }

  csrf(): string {
    return this.state().csrf;
  }

  beginAuthenticationEpoch(): void {
    const epoch = crypto.randomUUID();
    this.fence.advance(AccessContext.Customer);
    this.authenticationEpoch.set(epoch);
    try { sessionStorage.setItem(this.epochKey, epoch); } catch { /* In-memory fencing remains available. */ }
    this.authenticationChanges.next(epoch);
  }

  private invalidateChangedPrincipal(principal?: CustomerProfile | CustomerSessionResult): void {
    if (principal && this.principal() && (principal.id ?? principal.email) !== this.actorIdentity()) this.beginAuthenticationEpoch();
  }

  private readEpoch(): string {
    try {
      const epoch = sessionStorage.getItem(this.epochKey);
      if (epoch && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(epoch)) return epoch;
    } catch { /* Storage is optional for session reads. */ }
    const epoch = crypto.randomUUID();
    try { sessionStorage.setItem(this.epochKey, epoch); } catch { /* In-memory fencing remains available. */ }
    return epoch;
  }

  clear(): void {
    this.beginAuthenticationEpoch();
    this.state.set({ authenticated: false, principal: null, csrf: '' });
    this.publishActor();
  }
}
