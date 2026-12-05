import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { mapProductSummary } from '../data/mappers/http-mappers';
import { ProductTileComponent } from './product-tile.component';

describe('Product tile promotion', () => {
  it('requires positive savings on the representative quote before showing any promotion', () => {
    TestBed.configureTestingModule({imports:[ProductTileComponent],providers:[provideRouter([])]});
    const fixture = TestBed.createComponent(ProductTileComponent);
    const variant = (sku: string, base: number, effective: number) => ({
      id:sku,sku,status:'ACTIVE',availability:'UNAVAILABLE',
      inventory:{sku,state:'MISSING',available:null,reserved:null,safety:null,onHand:null,saleable:null},
      pricePolicy:{mode:'OVERRIDE',base},
      price:{state:'KNOWN',price:{base,original:base,effective,offer:{id:'TECHNICAL-ID',name:'Precio especial'}}},
    });
    const show = (cheapest: number) => {
      const product = mapProductSummary({id:'P',sku:'A',name:'Producto',status:'ACTIVE',productBasePrice:100,
        variants:[variant('A',100,cheapest),variant('B',500,200)]});
      fixture.componentRef.setInput('product',product);
      fixture.detectChanges();
      return fixture.nativeElement as HTMLElement;
    };
    const root = show(100);
    expect(root.textContent).toMatch(/Desde\s+ARS\s+100,00/);
    expect(root.querySelector('.sc-off, s')).toBeNull();
    expect(root.textContent).not.toMatch(/Antes|Oferta|TECHNICAL-ID/);
    show(0);
    expect(root.querySelector('s')?.textContent).toMatch(/ARS\s+100,00/);
    expect(root.textContent).toMatch(/Desde\s+ARS\s+0,00/);
    expect(root.querySelector('.sc-off')?.textContent).toBe('Oferta');
  });
});
