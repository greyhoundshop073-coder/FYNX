import assert from 'node:assert/strict';
import { marketplacePayoutWebhookAccountingMatches, reconcileTransferEvent } from './marketplacePaystackWebhook.js';

const operation = (overrides = {}) => ({ id:'operation-1', order_id:'order-1', status:'PENDING', amount:'950.00', currency:'NGN', provider_reference:'fynx-payout-order-1', metadata:{marketplaceFee:50}, ...overrides });
const escrow = (overrides = {}) => ({ id:'escrow-1', amount:'1000.00', currency:'NGN', status:'RELEASE_PENDING', ...overrides });
const transfer = (overrides = {}) => ({ reference:'fynx-payout-order-1', status:'success', amount:95000, currency:'NGN', ...overrides });
function fakeClient({ op=operation(), protectedEscrow=escrow() } = {}) {
  const calls=[];
  return { calls, async query(sql,params=[]) {
    const normalized=String(sql).replace(/\s+/g,' ').trim();
    if(normalized.startsWith('SELECT f.id,f.order_id,f.status')) return {rows:[op],rowCount:1};
    if(normalized.startsWith('SELECT id,amount,currency,status FROM marketplace_escrows')) return {rows:protectedEscrow?[protectedEscrow]:[],rowCount:protectedEscrow?1:0};
    if(normalized.startsWith('SELECT id,buyer_id,payment_method,total_amount,currency')) return {rows:[{id:op.order_id,buyer_id:'buyer-1',payment_method:'PAYSTACK',total_amount:'1000.00',currency:'NGN'}],rowCount:1};
    calls.push({sql:normalized,params}); return {rows:[],rowCount:1};
  }};
}
const find=(client,fragment)=>client.calls.find(call=>call.sql.includes(fragment));

assert.equal(marketplacePayoutWebhookAccountingMatches(operation(),escrow()),true);
assert.equal(marketplacePayoutWebhookAccountingMatches(operation(),escrow({amount:'999.99'})),false);
assert.equal(marketplacePayoutWebhookAccountingMatches(operation(),escrow({currency:'USD'})),false);
assert.equal(marketplacePayoutWebhookAccountingMatches(operation({metadata:{marketplaceFee:-1}}),escrow()),false);

{
 const c=fakeClient({protectedEscrow:escrow({status:'RELEASE_ELIGIBLE'})});
 await reconcileTransferEvent(c,'transfer.success',transfer());
 const blocked=find(c,"SET status='BLOCKED'");
 assert.ok(blocked); assert.match(blocked.params[0],/escrow was not release-pending/);
 assert.ok(find(c,"SET status='DISPUTED'")); assert.equal(find(c,"SET status='SUCCEEDED'"),undefined);
}
{
 const c=fakeClient({protectedEscrow:escrow({amount:'999.00'})});
 await reconcileTransferEvent(c,'transfer.success',transfer());
 const blocked=find(c,"SET status='BLOCKED'");
 assert.ok(blocked); assert.match(blocked.params[0],/accounting does not reconcile/);
 assert.ok(find(c,"SET status='DISPUTED'")); assert.equal(find(c,"SET status='SUCCEEDED'"),undefined);
}
{
 const c=fakeClient({protectedEscrow:null});
 await reconcileTransferEvent(c,'transfer.success',transfer());
 assert.ok(find(c,"SET status='BLOCKED'")); assert.equal(find(c,"SET status='SUCCEEDED'"),undefined);
}
{
 const c=fakeClient({op:operation({status:'FAILED'}),protectedEscrow:escrow({status:'RELEASE_ELIGIBLE'})});
 await reconcileTransferEvent(c,'transfer.success',transfer());
 assert.ok(find(c,"SET status='BLOCKED'")); assert.ok(find(c,"SET status='DISPUTED'"));
}
{
 const c=fakeClient({op:operation({status:'SUCCEEDED'}),protectedEscrow:escrow({status:'RELEASED'})});
 await reconcileTransferEvent(c,'transfer.success',transfer());
 assert.equal(c.calls.length,0);
}
{
 const c=fakeClient();
 await reconcileTransferEvent(c,'transfer.success',transfer());
 assert.ok(find(c,"SET status='SUCCEEDED'")); assert.ok(find(c,"SET status='RELEASED'"));
 assert.ok(find(c,"INSERT INTO marketplace_ledger_entries"));
}
{
 const c=fakeClient();
 await reconcileTransferEvent(c,'transfer.success',transfer({amount:94999}));
 const blocked=find(c,"SET status='BLOCKED'");
 assert.ok(blocked); assert.match(blocked.params[0],/amount or currency does not match/);
 assert.ok(find(c,"SET status='DISPUTED'")); assert.equal(find(c,"SET status='SUCCEEDED'"),undefined);
}
{
 const c=fakeClient();
 await reconcileTransferEvent(c,'transfer.success',transfer({status:'failed'}));
 const blocked=find(c,"SET status='BLOCKED'");
 assert.ok(blocked); assert.match(blocked.params[0],/event and transfer status do not agree/);
 assert.ok(find(c,"SET status='DISPUTED'")); assert.equal(find(c,"SET status='SUCCEEDED'"),undefined);
}
{
 const c=fakeClient();
 await reconcileTransferEvent(c,'transfer.failed',transfer({status:'success'}));
 const blocked=find(c,"SET status='BLOCKED'");
 assert.ok(blocked); assert.match(blocked.params[0],/event and transfer status do not agree/);
 assert.ok(find(c,"SET status='DISPUTED'")); assert.equal(find(c,"SET status='SUCCEEDED'"),undefined);
}
{
 const c=fakeClient();
 await reconcileTransferEvent(c,'transfer.success',transfer({currency:'USD'}));
 const blocked=find(c,"SET status='BLOCKED'");
 assert.ok(blocked); assert.match(blocked.params[0],/amount or currency does not match/);
 assert.ok(find(c,"SET status='DISPUTED'")); assert.equal(find(c,"SET status='SUCCEEDED'"),undefined);
}
console.log('Marketplace payout webhook reconciliation regression cases passed');
