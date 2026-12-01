import { ChangeDetectionStrategy, Component, EventEmitter, Input, Output } from '@angular/core';
import { DatePipe } from '@angular/common';
import { emptyWalletSnapshot, WalletReadSnapshot, WalletReadState } from '../../domain/loyalty/wallet-read-state';

@Component({
  selector:'sc-checkout-wallet-view',imports:[DatePipe],changeDetection:ChangeDetectionStrategy.OnPush,
  template:`<section class="wallet" aria-label="Tu saldo de puntos" [attr.aria-busy]="snapshot.state === State.Loading">
    <header><h3>Tu saldo de puntos</h3><button type="button" class="sc-btn sc-btn--ghost" [attr.aria-disabled]="!snapshot.state.canRefresh" (click)="snapshot.state.canRefresh && refresh.emit()">Actualizar saldo</button></header>
    <p role="status">{{ snapshot.state.label }}</p>
    @if (snapshot.wallet; as wallet) {
      <dl><div><dt>Disponibles</dt><dd>{{ wallet.availablePoints }}</dd></div><div><dt>Reservados</dt><dd>{{ wallet.heldPoints }}</dd></div><div><dt>Pendientes de recuperación</dt><dd>{{ wallet.recoveryPendingPoints }}</dd></div></dl>
      @if (wallet.availablePoints === '0') { <p>No tenés puntos disponibles.</p> }
      @if (wallet.nextExpiryAt) { <p>Próximo vencimiento: <strong>{{ wallet.nextExpiryPoints }} puntos</strong> el <time [attr.datetime]="wallet.nextExpiryAt">{{ wallet.nextExpiryAt | date:'dd/MM/yyyy HH:mm':'UTC' }}</time> UTC.</p> }
      @else { <p>Sin próximo vencimiento informado.</p> }
      <p class="wallet__hint">El saldo es informativo. La disponibilidad y el descuento se confirman al cotizar; no cambian el total de tu compra por sí solos.</p>
    }
  </section>`,
  styles:[`.wallet{border:1px solid var(--sc-color-border,#ccd3db);border-radius:.75rem;padding:1rem;margin:1rem 0;overflow-wrap:anywhere}.wallet header{display:flex;align-items:center;justify-content:space-between;gap:1rem;flex-wrap:wrap}.wallet h3{margin:0}.wallet button{min-height:44px}.wallet dl{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,12rem),1fr));gap:1rem}.wallet dt{font-size:.9rem}.wallet dd{margin:.3rem 0 0;font-size:1.2rem;font-weight:700;font-variant-numeric:tabular-nums}.wallet__hint{font-size:.9rem}`],
})
export class CheckoutWalletViewComponent {
  protected readonly State = WalletReadState;
  @Input() snapshot: WalletReadSnapshot = emptyWalletSnapshot();
  @Output() readonly refresh = new EventEmitter<void>();
}
