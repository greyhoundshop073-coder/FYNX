export function marketplacePayoutsNotice(env = process.env) {
  if (env.FYNX_PAYSTACK_REGISTERED_BUSINESS_APPROVED !== 'true') {
    return 'Paystack Registered Business verification is required before FYNX seller bank transfers can be enabled.';
  }
  if (env.FYNX_MARKETPLACE_SETTLEMENT_MODEL_APPROVED !== 'true') {
    return 'Paystack confirmation of the FYNX marketplace seller-settlement model is required before seller transfers can be enabled.';
  }
  if (env.FYNX_MARKETPLACE_PAYOUTS_APPROVED !== 'true') {
    return 'FYNX seller payout approval is still pending.';
  }
  if (typeof env.PAYSTACK_SECRET_KEY !== 'string' || !env.PAYSTACK_SECRET_KEY.trim()) {
    return 'Paystack payout credentials are not configured.';
  }
  return null;
}

export function marketplacePayoutsEnabled(env = process.env) {
  return marketplacePayoutsNotice(env) === null;
}


/**
 * The current seller payout account flow is specifically the Nigerian NUBAN
 * route. Keep it NGN-only until a separately approved Paystack transfer route
 * and verified recipient flow exist for another currency.
 */
export function marketplacePayoutCurrencyNotice(currency) {
  const normalized = String(currency || '').trim().toUpperCase();
  if (normalized === 'NGN') return null;
  if (normalized === 'USD') {
    return 'USD seller payouts are not supported by the configured Nigerian bank-transfer route. Seller settlement remains unavailable for USD orders until Paystack confirms and FYNX implements an approved USD transfer route.';
  }
  return 'Marketplace seller payouts are currently supported only in NGN.';
}
