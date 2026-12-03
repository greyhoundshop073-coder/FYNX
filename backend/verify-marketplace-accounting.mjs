import fs from 'node:fs';

const read = (name) => fs.readFileSync(new URL(name, import.meta.url), 'utf8');
const transactions = read('./marketplaceTransactions.js');
const settlement = read('./marketplaceSettlement.js');
const worker = read('./marketplaceSettlementWorker.js');
const paymentState = read('./marketplacePaymentState.js');
const quote = read('./marketplaceCheckout.js');
const protectedCheckout = read('./marketplaceCheckoutOrder.js');
const webhook = read('./marketplacePaystackWebhook.js');

const checks = [
  ['server calculates marketplace fees', transactions.includes('FYNX_MARKETPLACE_FEE_BPS') && transactions.includes('rawFee=Math.round')],
  ['fee policy is snapshotted on the order', transactions.includes('fee_policy') && transactions.includes('fee_policy_version') && transactions.includes('provider_fee_payer')],
  ['buyer and seller fee shares are authoritative', transactions.includes('marketplace_fee_buyer') && transactions.includes('marketplace_fee_seller') && transactions.includes('sellerNetAmount')],
  ['buyer total includes only authoritative server components', transactions.includes('buyerTotal=Math.round((productSubtotal+deliveryFee+marketplaceFeeBuyer)*100)/100')],
  ['seller net subtracts seller-paid marketplace fee', transactions.includes('sellerNetAmount=Math.round((productSubtotal+deliveryFee-marketplaceFeeSeller)*100)/100')],
  ['new checkout paths always assign Marketplace commission to the seller', transactions.includes("const mode = 'SELLER'") && quote.includes("const mode = 'SELLER'") && transactions.includes('const buyerShare=0;') && quote.includes('const buyerShare = 0;') && !transactions.includes('FYNX_MARKETPLACE_FEE_MODE') && !quote.includes('FYNX_MARKETPLACE_FEE_MODE')],
  ['protected single and multi orders reject buyer-paid or split-fee quotes', protectedCheckout.includes("feeMode !== 'SELLER'") && protectedCheckout.includes('marketplaceFeeBuyer > 0.02') && protectedCheckout.includes('Math.abs(totalFee - marketplaceFeeSeller) > 0.02') && protectedCheckout.includes('sellerNetAmount - (productSubtotal + deliveryFee - marketplaceFeeSeller)')],
  ['default seller marketplace commission is five percent', transactions.includes("process.env.FYNX_MARKETPLACE_FEE_BPS || '500'")],
  ['legacy orders receive safe zero-fee accounting defaults', transactions.includes("fee_policy=COALESCE(fee_policy,'ZERO')") && transactions.includes("seller_net_amount=COALESCE(seller_net_amount,total_amount)")],
  ['payout is created from seller net, not raw buyer total', settlement.includes('sellerNetAmount = Number(order.seller_net_amount') && settlement.includes('amount,currency,metadata')],
  ['payout operation carries protected amount and fee snapshot', settlement.includes('escrowAmount: protectedAmount') && settlement.includes('marketplaceFee') && settlement.includes('sellerNetAmount')],
  ['payout reconciles seller net plus marketplace fee to escrow', settlement.includes('sellerNetAmount + marketplaceFee') && settlement.includes('Math.round((sellerNetAmount + marketplaceFee) * 100) / 100 !== protectedAmount')],
  ['successful payout records marketplace fee in ledger', worker.includes("'fynx_marketplace_fee','FEE'") && worker.includes('MARKETPLACE-FEE-${operation.order_id}')],
  ['Paystack provider fee is stored on payment confirmation', paymentState.includes('payment_provider_fee=$2') && paymentState.includes('providerFee')],
  ['Paystack webhook supplies provider fee to the transition layer', webhook.includes('providerFee: transaction.fees')],
  ['payment verification supplies provider fee to the transition layer', read('./marketplaceReputation.js').includes('providerFee: transaction.fees')],
  ['seller earnings summary is authenticated and scoped to the signed-in seller', settlement.includes("app.get('/api/marketplace/settlement/seller/summary', auth") && settlement.includes('WHERE o.seller_id = $1')],
  ['seller gross product sales exclude delivery charges', settlement.includes('COALESCE(o.product_subtotal, 0) AS product_subtotal') && settlement.includes('THEN product_subtotal ELSE 0 END), 0) AS gross_sales')],
  ['seller delivery fees are reported separately from product sales', settlement.includes('COALESCE(o.delivery_fee, 0) AS delivery_fee') && settlement.includes('THEN delivery_fee ELSE 0 END), 0) AS delivery_fees')],
  ['seller commission summary uses only the seller-paid fee share', settlement.includes('THEN marketplace_fee_seller ELSE 0 END), 0) AS marketplace_fees')],
  ['seller net earnings summary uses the authoritative seller-net amount', settlement.includes('THEN seller_net_amount ELSE 0 END), 0) AS net_earnings')],
  ['seller summary returns product, delivery, fee and net fields in aggregate and per-order history', settlement.includes('deliveryFees: Number(row.delivery_fees || 0)') && settlement.includes('productSubtotal: Number(row.product_subtotal || 0)') && settlement.includes('deliveryFee: Number(row.delivery_fee || 0)') && settlement.includes('marketplaceFees: Number(row.marketplace_fees || 0)') && settlement.includes('netEarnings: Number(row.net_earnings || 0)')]
];

const failed = checks.filter(([, ok]) => !ok).map(([name]) => name);
for (const [name, ok] of checks) console.log(`${ok ? 'PASS' : 'FAIL'}: ${name}`);
if (failed.length) process.exit(1);
console.log(`Marketplace accounting verification passed: ${checks.length}/${checks.length}`);
