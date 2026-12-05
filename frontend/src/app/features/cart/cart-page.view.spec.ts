import { CheckoutLoyaltySelection } from '../../domain/cart/checkout-loyalty-selection';
import { DeliveryQuote } from '../../domain/cart/delivery';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { CustomerCartAccess } from '../../domain/cart/customer-cart-access';
import { CartFailureKind, type CartState } from './cart.store';
import { CartCurrency } from '../../domain/cart/cart-currency';
import { CartPageViewComponent } from './cart-page.view';
import { CheckoutAttemptState } from '../../domain/cart/checkout-attempt-state';
import { AddressReadState } from '../../domain/customer/address-read-state';

describe('CartPageViewComponent', () => {
  it('offers an explicit full removal command even when the line has multiple units', () => {
    TestBed.configureTestingModule({ imports: [CartPageViewComponent], providers: [provideRouter([])] });
    const fixture = TestBed.createComponent(CartPageViewComponent);
    const state: CartState = {loyaltySelection:CheckoutLoyaltySelection.None,deliveryQuote:DeliveryQuote.Unknown,attemptCommand:null,attemptAddress:null,
      addressReadState: AddressReadState.Idle, addressErrorMessage: '', checkoutAttemptState: CheckoutAttemptState.Idle, checkoutErrorMessage: '',
      loading: false,
      errorMessage: '',
      cart: { revision: 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', currency: CartCurrency.Ars, lines: [{ sku: 'RETIRED', name: 'Taladro', quantity: 3, originalUnitPrice: 100, discountAmount: 0, offerRef: null, campaignRef: null, effectiveUnitPrice: 100 }] },
      addresses: [],
      addressId: '',
      idempotencyKey: 'attempt',
      receipt: null,
      failureKind: CartFailureKind.None,
    };
    fixture.componentRef.setInput('state', state);
    fixture.componentRef.setInput('access', CustomerCartAccess.Ready);
    const emitted: { sku: string; quantity: number }[] = [];
    fixture.componentInstance.quantityChange.subscribe((command) => emitted.push(command));
    fixture.detectChanges();

    const cells = Array.from<HTMLTableCellElement>(fixture.nativeElement.querySelectorAll('tbody td'));
    expect(cells.slice(1,3).map(cell => cell.textContent?.replace(/\s/g, ' ').trim())).toEqual(['ARS 100,00','ARS 300,00']);
    expect(fixture.nativeElement.querySelector('.sc-summary__label').textContent).toBe('Total de productos');
    expect(fixture.nativeElement.textContent).not.toMatch(/efectivo/i);
    const remove = fixture.nativeElement.querySelector('button[aria-label="Eliminar Taladro del carrito"]') as HTMLButtonElement;
    expect(remove).toBeTruthy();
    remove.click();

    expect(emitted).toEqual([{ sku: 'RETIRED', quantity: 0 }]);
  });
});
