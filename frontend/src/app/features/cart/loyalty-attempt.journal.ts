import { Injectable } from '@angular/core';
import { decimal, exact, LoyaltyCommand, LoyaltyRecoveryState, uuid } from '../../domain/loyalty/customer-loyalty';
export interface LoyaltyJournalRead { readonly state: LoyaltyRecoveryState; readonly command: LoyaltyCommand | null; }
/** Only the exact intent is durable. A missing receipt never releases it. */
@Injectable({ providedIn: 'root' })
export class LoyaltyAttemptJournal {
  private readonly key = 'sc:customer-loyalty-attempt:v1';
  read(actor: string, epoch: string): LoyaltyJournalRead {
    const corrupt = { state: LoyaltyRecoveryState.Corrupt, command: null };
    if (!decimal(actor, true) || !uuid(epoch)) return corrupt;
    try {
      const text = sessionStorage.getItem(this.key);
      if (text === null) return { state: LoyaltyRecoveryState.Clear, command: null };
      const raw: unknown = JSON.parse(text);
      if (!exact(raw, 'version,realm,actor,epoch,command') || raw['version'] !== 1 || raw['realm'] !== 'CUSTOMER' || !decimal(raw['actor'], true) || !uuid(raw['epoch'])) return corrupt;
      if (raw['actor'] !== actor || raw['epoch'] !== epoch) { sessionStorage.removeItem(this.key); return { state: LoyaltyRecoveryState.Clear, command: null }; }
      const command = LoyaltyCommand.fromJournal(raw['command']);
      return command.known ? { state: LoyaltyRecoveryState.Uncertain, command } : corrupt;
    } catch { return corrupt; }
  }
  begin(actor: string, epoch: string, command: LoyaltyCommand): boolean {
    if (!command.known || this.read(actor, epoch).state !== LoyaltyRecoveryState.Clear) return false;
    try {
      sessionStorage.setItem(this.key, JSON.stringify({ version: 1, realm: 'CUSTOMER', actor, epoch, command: command.toJournal() }));
      return this.read(actor, epoch).command?.id === command.id;
    } catch { return false; }
  }
  release(actor: string, epoch: string, command: LoyaltyCommand): boolean {
    if (this.read(actor, epoch).command?.id !== command.id) return false;
    try { sessionStorage.removeItem(this.key); return this.read(actor, epoch).state === LoyaltyRecoveryState.Clear; } catch { return false; }
  }
  invalidate(): void { try { sessionStorage.removeItem(this.key); } catch { /* Failed removal remains fail-closed on read. */ } }
}
