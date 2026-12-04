import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { mapCustomerOrder } from '../../data/mappers/http-mappers';
import { CustomerOrder } from '../../domain/order/order.entity';
import { CustomerOrderReadAuthority, CustomerOrderReadPhase } from '../../domain/order/customer-order-read-state';
import { CustomerOrderDetailViewComponent } from './customer-order-detail.view';
import { CustomerOrdersViewComponent } from './customer-orders.view';
import { OrderStatus } from '../../domain/order/commerce-states';

const unavailable = { state: 'UNAVAILABLE', value: null, reason: 'SOURCE_MISSING' };
function order(orderNumber: string | null = 'SC-481'): CustomerOrder {
  return mapCustomerOrder({
    id: '87', orderNumber, createdAt: '2026-11-08T02:30:00Z', updatedAt: '2026-11-08T03:30:00Z',
    orderStatus: 'PAID', paymentStatus: 'APPROVED', shipmentStatus: 'DELIVERED', tracking: null,
    currency: 'ARS', subtotal: 100.5, shippingCost: 0, total: 100.5,
    deliveryDecision: { state: 'LEGACY_MISSING_BLOCK', value: null },
    lines: [{ sku: 'DRILL-18V', name: 'Taladro', quantity: 1, originalUnitPrice: 100.5, effectiveUnitPrice: 100.5, discountAmount: 0 }],
    buyerName: unavailable, buyerEmail: unavailable, payment: { state: 'KNOWN', value: 'APPROVED', reason: null },
    delivery: unavailable, timeline: { state: 'KNOWN', value: [], reason: null }, returnEligibility: 'ELIGIBLE',
  });
}

describe('buyer order history views', () => {
  it('shows public order number while keeping technical ID only in the route', () => {
    TestBed.configureTestingModule({ imports: [CustomerOrdersViewComponent, CustomerOrderDetailViewComponent], providers: [provideRouter([])] });
    const list = TestBed.createComponent(CustomerOrdersViewComponent);
    list.componentInstance.authority = CustomerOrderReadAuthority.Ready;
    list.componentInstance.phase = CustomerOrderReadPhase.Loaded;
    list.componentInstance.orders = [order()]; list.detectChanges();
    const link = (list.nativeElement as HTMLElement).querySelector('a[href="/customer/orders/87"]')!;
    expect(link.textContent).toContain('SC-481');
    expect(link.textContent).not.toContain('87');
    expect((list.nativeElement as HTMLElement).querySelector('.sc-badge--warn')).toBeNull();
    const detail = TestBed.createComponent(CustomerOrderDetailViewComponent);
    detail.componentInstance.authority = CustomerOrderReadAuthority.Ready;
    detail.componentInstance.phase = CustomerOrderReadPhase.Loaded;
    detail.componentInstance.order = order(); detail.detectChanges();
    expect((detail.nativeElement as HTMLElement).querySelector('h1')?.textContent).toContain('SC-481');
    expect((detail.nativeElement as HTMLElement).querySelector('h1')?.textContent).not.toContain('87');
  });

  it('uses an honest fallback when public number is unavailable and keeps the detail H1 during loading', () => {
    TestBed.configureTestingModule({ imports: [CustomerOrdersViewComponent, CustomerOrderDetailViewComponent], providers: [provideRouter([])] });
    const list = TestBed.createComponent(CustomerOrdersViewComponent);
    list.componentInstance.authority = CustomerOrderReadAuthority.Ready;
    list.componentInstance.phase = CustomerOrderReadPhase.Loaded;
    list.componentInstance.orders = [order(null)]; list.detectChanges();
    const link = (list.nativeElement as HTMLElement).querySelector('a[href="/customer/orders/87"]')!;
    expect(link.textContent?.trim()).toBe('Ver detalle del pedido');
    const detail = TestBed.createComponent(CustomerOrderDetailViewComponent);
    detail.componentInstance.authority = CustomerOrderReadAuthority.Ready;
    detail.componentInstance.loading = true; detail.detectChanges();
    expect((detail.nativeElement as HTMLElement).querySelector('h1')?.textContent).toContain('Detalle del pedido');
    detail.componentInstance.loading = false; detail.componentInstance.phase = CustomerOrderReadPhase.Loaded;
    detail.componentInstance.order = order(null); detail.detectChanges();
    expect((detail.nativeElement as HTMLElement).querySelector('h1')?.textContent).toContain('Detalle del pedido');
    expect((detail.nativeElement as HTMLElement).querySelector('h1')?.textContent).not.toContain('87');
  });

  it('shows a buyer-facing empty message based on the typed query and keeps error and loading distinct', () => {
    TestBed.configureTestingModule({ imports: [CustomerOrdersViewComponent], providers: [provideRouter([])] });
    const list = TestBed.createComponent(CustomerOrdersViewComponent);
    list.componentInstance.authority = CustomerOrderReadAuthority.Ready;
    list.componentInstance.phase = CustomerOrderReadPhase.Loaded;
    list.detectChanges();
    const body = () => (list.nativeElement as HTMLElement).textContent ?? '';
    expect(body()).toContain('Todavía no tenés pedidos.');
    expect(body()).not.toContain('Cuenta customer');
    list.componentRef.setInput('query', { page: 0, size: 25, orderStatus: OrderStatus.Paid });
    list.detectChanges();
    expect(body()).toContain('No encontramos pedidos con esos filtros.');
    list.componentRef.setInput('query', { page: 1, size: 25, orderStatus: OrderStatus.Paid });
    list.detectChanges();
    expect(body()).toContain('No hay pedidos en esta página.');
    const previous = (list.nativeElement as HTMLElement).querySelector<HTMLButtonElement>('nav[aria-label="Páginas de órdenes"] button')!;
    previous.focus();
    expect(document.activeElement).toBe(previous);
    list.componentRef.setInput('loading', true);
    list.detectChanges();
    expect(body()).not.toContain('No hay pedidos en esta página.');
    expect(body()).not.toContain('Página 2');
    expect(body()).not.toContain('Hay más órdenes.');
    expect(document.activeElement).toBe(previous);
    expect(previous.getAttribute('aria-disabled')).toBe('true');
    const emit = vi.spyOn(list.componentInstance.queryChange, 'emit');
    previous.click();
    expect(emit).not.toHaveBeenCalled();
    list.componentRef.setInput('loading', false);
    list.componentRef.setInput('error', 'No pudimos cargar los pedidos.');
    list.detectChanges();
    expect(body()).toContain('Reintentar');
    expect(body()).not.toContain('No hay pedidos en esta página.');
    expect(body()).not.toContain('Página 2');
  });

  it('does not expose stale buyer history when authority or read phase is unavailable', () => {
    TestBed.configureTestingModule({ imports: [CustomerOrdersViewComponent, CustomerOrderDetailViewComponent], providers: [provideRouter([])] });
    const list = TestBed.createComponent(CustomerOrdersViewComponent);
    list.componentInstance.orders = [order()];
    list.componentInstance.phase = CustomerOrderReadPhase.Loaded;
    list.detectChanges();
    expect((list.nativeElement as HTMLElement).textContent).not.toContain('SC-481');
    list.componentRef.setInput('authority', CustomerOrderReadAuthority.Ready);
    list.detectChanges();
    expect((list.nativeElement as HTMLElement).textContent).toContain('SC-481');
    list.componentRef.setInput('phase', CustomerOrderReadPhase.Loading);
    list.detectChanges();
    expect((list.nativeElement as HTMLElement).textContent).not.toContain('SC-481');
    const detail = TestBed.createComponent(CustomerOrderDetailViewComponent);
    detail.componentInstance.order = order();
    detail.componentInstance.phase = CustomerOrderReadPhase.Loaded;
    detail.detectChanges();
    expect((detail.nativeElement as HTMLElement).textContent).not.toContain('SC-481');
    detail.componentRef.setInput('authority', CustomerOrderReadAuthority.Ready);
    detail.detectChanges();
    expect((detail.nativeElement as HTMLElement).textContent).toContain('SC-481');
    expect((detail.nativeElement as HTMLElement).textContent).toContain('Taladro');
    detail.componentRef.setInput('phase', CustomerOrderReadPhase.Loading);
    detail.detectChanges();
    expect((detail.nativeElement as HTMLElement).textContent).not.toContain('SC-481');
    expect((detail.nativeElement as HTMLElement).textContent).not.toContain('Taladro');
    for (const phase of [CustomerOrderReadPhase.Idle, CustomerOrderReadPhase.Failed, CustomerOrderReadPhase.Unknown]) {
      detail.componentRef.setInput('phase', phase);
      detail.detectChanges();
      expect((detail.nativeElement as HTMLElement).textContent).not.toContain('SC-481');
    }
    detail.componentRef.setInput('phase', CustomerOrderReadPhase.Loaded);
    detail.detectChanges();
    expect((detail.nativeElement as HTMLElement).textContent).toContain('SC-481');
    detail.componentRef.setInput('authority', CustomerOrderReadAuthority.Unknown);
    detail.detectChanges();
    expect((detail.nativeElement as HTMLElement).textContent).not.toContain('SC-481');
  });
});
