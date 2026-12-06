import { productsTotal } from '../../domain/cart/delivery';
import { CommercialAmountPipe } from '../../shared/commercial-amount';
import { ChangeDetectionStrategy, Component, EventEmitter, Input, Output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { CartLine } from '../../domain/cart/cart.entity';
import { CustomerCartAccess } from '../../domain/cart/customer-cart-access';
import { CartState } from './cart.store';
import { FeatureStatusComponent } from '../../shared/feature-status.component';
import { ReturnDestination } from '../../domain/access/return-destination';

@Component({
  selector: 'sc-cart-page-view',
  imports: [CommercialAmountPipe, RouterLink, FeatureStatusComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './cart-page.view.html',
})
export class CartPageViewComponent {
  protected readonly loginDestination = ReturnDestination.Cart;
  @Input({ required: true }) state!: CartState;
  @Input() access = CustomerCartAccess.Unknown;
  @Output() readonly selectCustomer = new EventEmitter<void>();
  @Output() readonly quantityChange = new EventEmitter<{ sku: string; quantity: number }>();
  @Output() readonly retry = new EventEmitter<void>();

  get total(): number | null {
    return productsTotal(this.state.cart.lines);
  }

  lineSubtotal(line: CartLine): number | null {
    return productsTotal([line]);
  }
}
