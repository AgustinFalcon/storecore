import { CommercialAmountPipe } from './commercial-amount';
import { CartCurrency } from '../domain/cart/cart-currency';
import { ChangeDetectionStrategy, Component, Input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { CatalogPricePresentation } from '../domain/catalog/variant-price';
import { ProductSummary } from '../domain/catalog/product-summary.entity';

@Component({
  selector: 'sc-product-tile',
  imports: [CommercialAmountPipe, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <article class="sc-tile">
      @if (presentation.original !== null) {
        <span class="sc-off">Oferta</span>
      }
      <a class="sc-tile__media" [routerLink]="['/catalog', product.destinationSku || product.sku]" [attr.aria-label]="product.name">
        @if (product.imageUrl) {
          <img class="sc-tile__image" [src]="product.imageUrl" [alt]="product.name" />
        } @else {
          <span class="sc-tile__figure" aria-hidden="true"></span>
        }
      </a>
      <div class="sc-tile__body">
        <h3>
          <a [routerLink]="['/catalog', product.destinationSku || product.sku]">{{ product.name }}</a>
        </h3>
        <div class="sc-price-stack">
          @if (presentation.original !== null) {
            <p class="sc-price__was">Antes <s>{{ presentation.original | commercialAmount:currency }}</s></p>
          }
          <p class="sc-price">@if (presentation.known) { <span class="sc-price__kind">Precio</span> {{ presentation.label }} {{ presentation.quote?.effective | commercialAmount:currency }} } @else { {{ presentation.label }} }</p>
        </div>
      </div>
    </article>
  `,
})
export class ProductTileComponent {
  readonly currency = CartCurrency.Ars;
  @Input({ required: true }) product!: ProductSummary;
  @Input() offer = false;
  get presentation(): CatalogPricePresentation { return this.product.presentation ?? CatalogPricePresentation.Unknown; }
}
