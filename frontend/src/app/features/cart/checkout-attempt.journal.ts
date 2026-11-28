import { Injectable } from '@angular/core';
import { CheckoutCommand } from '../../domain/cart/cart.entity';
import { CheckoutCommandIntent } from '../../domain/cart/checkout-command-intent';
import { CheckoutAttemptState } from '../../domain/cart/checkout-attempt-state';
import { decimal, exact, uuid } from '../../domain/loyalty/customer-loyalty';

export interface CheckoutJournalRead { readonly state: CheckoutAttemptState; readonly command: CheckoutCommand | null; }
/** Durable before POST; uncertainty may only replay the same authenticated command. */
@Injectable({ providedIn: 'root' })
export class CheckoutAttemptJournal {
  private readonly key = 'sc:customer-checkout-attempt:v1';
  read(actor: string, epoch: string): CheckoutJournalRead {
    const corrupt = { state: CheckoutAttemptState.Unknown, command: null };
    if (!decimal(actor, true) || !uuid(epoch)) return corrupt;
    try {
      const text = sessionStorage.getItem(this.key);
      if (text === null) return { state: CheckoutAttemptState.Idle, command: null };
      const raw: unknown = JSON.parse(text);
      if (!exact(raw, 'version,realm,actor,epoch,command') || raw['version'] !== 1 || raw['realm'] !== 'CUSTOMER'
        || !decimal(raw['actor'], true) || !uuid(raw['epoch'])) return corrupt;
      if (raw['actor'] !== actor || raw['epoch'] !== epoch) {
        sessionStorage.removeItem(this.key);
        return sessionStorage.getItem(this.key) === null ? { state: CheckoutAttemptState.Idle, command: null } : corrupt;
      }
      const command = CheckoutCommandIntent.fromWire(raw['command']).command;
      return command ? { state: CheckoutAttemptState.Retryable, command } : corrupt;
    } catch { return corrupt; }
  }
  begin(actor: string, epoch: string, command: CheckoutCommand): boolean {
    if (this.read(actor, epoch).state !== CheckoutAttemptState.Idle) return false;
    try {
      const wire = CheckoutCommandIntent.wire(command);
      if (!CheckoutCommandIntent.fromWire(wire).command) return false;
      sessionStorage.setItem(this.key, JSON.stringify({ version: 1, realm: 'CUSTOMER', actor, epoch, command: wire }));
      return this.matches(actor, epoch, command);
    } catch { return false; }
  }
  matches(actor: string, epoch: string, command: CheckoutCommand): boolean {
    const restored = this.read(actor, epoch).command;
    try { return !!restored && JSON.stringify(CheckoutCommandIntent.wire(restored)) === JSON.stringify(CheckoutCommandIntent.wire(command)); }
    catch { return false; }
  }
  release(actor: string, epoch: string, command: CheckoutCommand): boolean {
    if (!this.matches(actor, epoch, command)) return false;
    try { sessionStorage.removeItem(this.key); return this.read(actor, epoch).state === CheckoutAttemptState.Idle; }
    catch { return false; }
  }
  invalidate(): void { try { sessionStorage.removeItem(this.key); } catch { /* A later read remains blocked. */ } }
}
