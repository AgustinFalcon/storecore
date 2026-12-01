import { CartStore } from './cart.store';
import { CheckoutPageComponent } from './checkout-page.component';
import { CheckoutWalletStore } from './checkout-wallet.store';

describe('CheckoutPageComponent retry routing', () => {
  it('loads the cart and checkout-owned addresses on initialization', () => {
    const store = {
      load: vi.fn(),
      ensureLoaded: vi.fn(),
      loadAddresses: vi.fn(),
    };
    const component = new CheckoutPageComponent(store as unknown as CartStore, {} as CheckoutWalletStore);

    component.ngOnInit();

    expect(store.ensureLoaded).toHaveBeenCalledOnce();
    expect(store.load).not.toHaveBeenCalled();
    expect(store.loadAddresses).toHaveBeenCalledOnce();
  });

  it('reloads both reads without replaying a checkout', () => {
    const store = {
      submitCheckout: vi.fn(),
      load: vi.fn(),
      loadAddresses: vi.fn(),
    };
    const component = new CheckoutPageComponent(store as unknown as CartStore, {} as CheckoutWalletStore);

    component.reload();

    expect(store.submitCheckout).not.toHaveBeenCalled();
    expect(store.load).toHaveBeenCalledOnce();
    expect(store.loadAddresses).toHaveBeenCalledOnce();
  });

  it('reloads reads when the failure is not a recoverable checkout attempt', () => {
    const store = {
      submitCheckout: vi.fn(),
      load: vi.fn(),
      loadAddresses: vi.fn(),
    };
    const component = new CheckoutPageComponent(store as unknown as CartStore, {} as CheckoutWalletStore);

    component.reload();

    expect(store.submitCheckout).not.toHaveBeenCalled();
    expect(store.load).toHaveBeenCalledOnce();
    expect(store.loadAddresses).toHaveBeenCalledOnce();
  });
});
