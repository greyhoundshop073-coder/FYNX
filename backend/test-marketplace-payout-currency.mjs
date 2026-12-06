import assert from 'node:assert/strict';
import { marketplacePayoutCurrencyNotice } from './marketplacePayoutEligibility.js';

assert.equal(marketplacePayoutCurrencyNotice('NGN'), null);
assert.equal(marketplacePayoutCurrencyNotice(' ngn '), null);

const usdNotice = marketplacePayoutCurrencyNotice('USD');
assert.match(usdNotice, /USD seller payouts are not supported/);
assert.match(usdNotice, /Paystack confirms and FYNX implements an approved USD transfer route/);

const unsupportedNotice = marketplacePayoutCurrencyNotice('EUR');
assert.match(unsupportedNotice, /supported only in NGN/);
assert.match(marketplacePayoutCurrencyNotice(''), /supported only in NGN/);

console.log('Marketplace payout currency tests GREEN (6 assertions)');
