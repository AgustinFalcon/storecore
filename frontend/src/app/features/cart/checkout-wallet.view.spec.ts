import {TestBed} from '@angular/core/testing';
import {CheckoutWalletViewComponent} from './checkout-wallet.view';
import {WalletReadState} from '../../domain/loyalty/wallet-read-state';
import {walletFromWire} from '../../domain/loyalty/customer-loyalty';
import {wallet} from '../../domain/loyalty/customer-loyalty.fixtures';

describe('wallet read presentation',()=>{
  it('keeps exact large values separate and never displays a stale balance while unavailable',()=>{
    const fixture=TestBed.createComponent(CheckoutWalletViewComponent);
    fixture.componentRef.setInput('snapshot',{state:WalletReadState.Ready,wallet:walletFromWire({...wallet(),availablePoints:'9223372036854775807',heldPoints:'9007199254740993'})});
    fixture.detectChanges();const root:HTMLElement=fixture.nativeElement;
    expect(root.querySelector('dl')?.textContent).toContain('9223372036854775807');
    expect(root.querySelector('dl')?.textContent).toContain('9007199254740993');
    const refresh=vi.fn();fixture.componentInstance.refresh.subscribe(refresh);
    fixture.componentRef.setInput('snapshot',{state:WalletReadState.Loading,wallet:null});fixture.detectChanges();
    const button=root.querySelector('button')!;button.click();expect(refresh).not.toHaveBeenCalled();expect(root.querySelector('dl')).toBeNull();
    fixture.componentRef.setInput('snapshot',{state:WalletReadState.Unavailable,wallet:null});fixture.detectChanges();
    expect(root.querySelector('[role=status]')?.textContent).toContain('No pudimos');button.click();expect(refresh).toHaveBeenCalledOnce();
  });
});
