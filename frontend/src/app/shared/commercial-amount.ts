import { Pipe, PipeTransform } from '@angular/core';
import { CartCurrency } from '../domain/cart/cart-currency';
import { isArsAmount } from '../domain/catalog/variant-price';

const pesos = new Intl.NumberFormat('es-AR', {
  style: 'currency', currency: CartCurrency.Ars.wire, currencyDisplay: 'code',
  minimumFractionDigits: 2, maximumFractionDigits: 2,
});

export function formatCommercialAmount(value: unknown, currency: CartCurrency): string {
  if (currency === CartCurrency.Unknown) return currency.label;
  return isArsAmount(value) ? pesos.format(value).replace(/\u00a0/g, ' ') : 'Importe no disponible';
}

@Pipe({ name: 'commercialAmount' })
export class CommercialAmountPipe implements PipeTransform {
  transform(value: unknown, currency: CartCurrency): string {
    return formatCommercialAmount(value, currency);
  }
}
