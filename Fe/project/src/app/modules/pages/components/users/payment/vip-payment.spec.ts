import { of, Subject } from 'rxjs';
import { PaymentComponent } from './payment.component';
describe('VIP checkout policy', () => {
  let component: PaymentComponent;
  let vip: any;
  beforeEach(() => {
    vip = jasmine.createSpyObj('vip', ['plan', 'me', 'checkout']);
    vip.plan.and.returnValue(of({code: 'VIP_30_DAYS', priceVnd: 49000, days: 30}));
    vip.me.and.returnValue(of({vip: false, legacyPermanent: false}));
    component = new PaymentComponent({} as any, {} as any, {} as any, {} as any, vip);
    component.ngOnInit();
  });
  it('renders the authoritative price and duration loaded from the backend', () => {
    expect(component.plan.priceVnd).toBe(49000);
    expect(component.plan.days).toBe(30);
  });
  it('sends only the plan code and blocks duplicate submissions', () => {
    const response = new Subject<any>(); vip.checkout.and.returnValue(response);
    component.payment(); component.payment();
    expect(vip.checkout).toHaveBeenCalledTimes(1);
    expect(vip.checkout).toHaveBeenCalledWith('VIP_30_DAYS');
    response.error({error: {message: 'Thử lại'}});
    expect(component.busy).toBe(false); expect(component.error).toBe('Thử lại');
  });
  it('does not sell another plan to a legacy perpetual VIP', () => {
    component.account = {vip: true, legacyPermanent: true}; component.payment();
    expect(vip.checkout).not.toHaveBeenCalled();
  });
});
