package com.lyly.audioeditor;

import android.app.Activity;

import com.android.billingclient.api.AcknowledgePurchaseParams;
import com.android.billingclient.api.BillingClient;
import com.android.billingclient.api.BillingClientStateListener;
import com.android.billingclient.api.BillingFlowParams;
import com.android.billingclient.api.BillingResult;
import com.android.billingclient.api.ProductDetails;
import com.android.billingclient.api.Purchase;
import com.android.billingclient.api.PendingPurchasesParams;
import com.android.billingclient.api.PurchasesUpdatedListener;
import com.android.billingclient.api.QueryProductDetailsParams;
import com.android.billingclient.api.QueryPurchasesParams;

import java.util.ArrayList;
import java.util.List;

/**
 * Google Play Billing: PRO subscription AdsConfig.PRO_PRODUCT_ID
 * ("pro_monthly"). PRO = NO ADS ONLY; every feature is free.
 *
 * Ownership is re-queried on launch/resume/restore: a
 * successful query with nothing owned reports
 * onOwnership(false, false) so the caller clears the local
 * subscription PRO (cancel/refund ends PRO; a valid rewarded
 * 24h is kept separately). A query ERROR never clears PRO:
 * offline subscribers keep what they paid for.
 *
 * Price comes from Play only (no hard-coded fallback), from
 * the base-plan offer chosen by ProLogic.chooseOffer, never
 * an intro offer picked blindly. Buy/Restore tapped before
 * Play is ready are queued and run when it connects, with
 * feedback to the user either way; background queries carry
 * userAction=false so they never steal the UI with toasts.
 */
public final class BillingManager implements PurchasesUpdatedListener {

    public interface Listener {
        /**
         * Result of a successful ownership query or purchase.
         * owned: active pro_monthly. pending: a purchase is
         * pending settlement (keep current state).
         * userAction: the user tapped Buy/Restore (feedback ok);
         * false = background launch/resume check (stay silent).
         */
        void onOwnership(boolean owned, boolean pending,
                         boolean userAction);
        /** Formatted price from Play, e.g. "$2.00". */
        void onPrice(String formattedPrice);
        /** Buy/Restore could not run (Play/product unavailable). */
        void onError(boolean userAction);
        /** User cancelled the Play purchase sheet. */
        void onCancelled();
    }

    private final Activity activity;
    private final Listener listener;
    private BillingClient client;
    private ProductDetails product;
    private boolean connecting;
    private boolean pendingBuy;
    private boolean pendingRestore;
    private long lastQueryMs;

    public BillingManager(Activity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;
    }

    /** Connect (if needed), load price, background ownership check. */
    public void start() {
        connect(new Runnable() {
            @Override public void run() {
                if (product == null) queryProduct();
                if (System.currentTimeMillis() - lastQueryMs
                        >= 30L * 1000) {
                    queryOwnership(false);
                }
                runPending();
            }
        });
    }

    /**
     * Background ownership re-check (launch/resume), throttled
     * so returning from every screen does not hammer Play.
     */
    public void refreshOwnership() {
        long now = System.currentTimeMillis();
        if (now - lastQueryMs < 30L * 1000) return;
        connect(new Runnable() {
            @Override public void run() { queryOwnership(false); }
        });
    }

    private void connect(final Runnable onReady) {
        if (client != null && client.isReady()) {
            if (onReady != null) onReady.run();
            return;
        }
        if (connecting) return;
        connecting = true;
        if (client == null) {
            client = BillingClient.newBuilder(activity)
                    .setListener(this)
                    // Billing 8: pending purchases need explicit
                    // params (one-time products = old behaviour;
                    // subscription pending state is also handled
                    // in handlePurchases). Auto-reconnection lets
                    // the library recover transient disconnects.
                    .enablePendingPurchases(
                            PendingPurchasesParams.newBuilder()
                                    .enableOneTimeProducts()
                                    .enablePrepaidPlans()
                                    .build())
                    .enableAutoServiceReconnection()
                    .build();
        }
        client.startConnection(new BillingClientStateListener() {
            @Override public void onBillingSetupFinished(BillingResult r) {
                connecting = false;
                if (r.getResponseCode() == BillingClient.BillingResponseCode.OK) {
                    if (onReady != null) onReady.run();
                    runPending();
                } else {
                    failPending();
                }
            }
            @Override public void onBillingServiceDisconnected() {
                connecting = false;
            }
        });
    }

    private void runPending() {
        if (pendingBuy) { pendingBuy = false; buy(); }
        if (pendingRestore) { pendingRestore = false; restore(); }
    }

    private void failPending() {
        if (pendingBuy || pendingRestore) {
            pendingBuy = false;
            pendingRestore = false;
            listener.onError(true);
        }
    }

    public boolean priceLoaded() { return product != null; }

    private void queryProduct() {
        if (client == null || !client.isReady()) return;
        List<QueryProductDetailsParams.Product> list =
                new ArrayList<QueryProductDetailsParams.Product>();
        list.add(QueryProductDetailsParams.Product.newBuilder()
                .setProductId(AdsConfig.PRO_PRODUCT_ID)
                .setProductType(BillingClient.ProductType.SUBS)
                .build());
        client.queryProductDetailsAsync(
                QueryProductDetailsParams.newBuilder()
                        .setProductList(list).build(),
                (result, queryResult) -> {
                    java.util.List<ProductDetails> details =
                            queryResult == null ? null
                            : queryResult.getProductDetailsList();
                    if (result.getResponseCode()
                            == BillingClient.BillingResponseCode.OK
                            && details != null && !details.isEmpty()) {
                        product = details.get(0);
                        String price = formattedPrice(product);
                        if (price != null) listener.onPrice(price);
                        if (pendingBuy) { pendingBuy = false; buy(); }
                    } else if (pendingBuy) {
                        pendingBuy = false;
                        listener.onError(true);
                    }
                });
    }

    /** Chosen (base-plan) offer, or null. */
    private ProductDetails.SubscriptionOfferDetails chosenOffer(
            ProductDetails pd) {
        List<ProductDetails.SubscriptionOfferDetails> offers =
                pd.getSubscriptionOfferDetails();
        if (offers == null || offers.isEmpty()) return null;
        List<ProLogic.Offer> facts = new ArrayList<ProLogic.Offer>();
        for (ProductDetails.SubscriptionOfferDetails o : offers) {
            int phases = 0;
            try {
                phases = o.getPricingPhases()
                        .getPricingPhaseList().size();
            } catch (Exception ignored) { }
            facts.add(new ProLogic.Offer(o.getOfferId(), phases));
        }
        int idx = ProLogic.chooseOffer(facts);
        return idx >= 0 ? offers.get(idx) : null;
    }

    String formattedPrice(ProductDetails pd) {
        try {
            ProductDetails.SubscriptionOfferDetails offer = chosenOffer(pd);
            if (offer == null) return null;
            List<ProductDetails.PricingPhase> phases =
                    offer.getPricingPhases().getPricingPhaseList();
            if (phases == null || phases.isEmpty()) return null;
            // Last phase = regular recurring price.
            return phases.get(phases.size() - 1).getFormattedPrice();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Launch the Play purchase sheet for pro_monthly. If Play
     * or the product is not loaded yet, the buy is queued and
     * launched as soon as it loads (caller shows a short
     * "price loading" note); it never fails silently.
     */
    public void buy() {
        if (client == null || !client.isReady()) {
            pendingBuy = true;
            connect(null);
            return;
        }
        if (product == null) {
            pendingBuy = true;
            queryProduct();
            return;
        }
        ProductDetails.SubscriptionOfferDetails offer = chosenOffer(product);
        if (offer == null) {
            listener.onError(true);
            return;
        }
        List<BillingFlowParams.ProductDetailsParams> params =
                new ArrayList<BillingFlowParams.ProductDetailsParams>();
        params.add(BillingFlowParams.ProductDetailsParams.newBuilder()
                .setProductDetails(product)
                .setOfferToken(offer.getOfferToken())
                .build());
        BillingResult r = client.launchBillingFlow(activity,
                BillingFlowParams.newBuilder()
                        .setProductDetailsParamsList(params).build());
        if (r.getResponseCode() != BillingClient.BillingResponseCode.OK) {
            listener.onError(true);
        }
    }

    /** Restore (user tap): query ownership with feedback. */
    public void restore() {
        if (client == null || !client.isReady()) {
            pendingRestore = true;
            connect(null);
            return;
        }
        queryOwnership(true);
    }

    /**
     * Query active subscriptions. Only a SUCCESSFUL query
     * reports ownership (owned or not); an error reports
     * onError for user actions and stays silent otherwise,
     * and never clears PRO.
     */
    private void queryOwnership(final boolean userAction) {
        if (client == null || !client.isReady()) return;
        lastQueryMs = System.currentTimeMillis();
        client.queryPurchasesAsync(
                QueryPurchasesParams.newBuilder()
                        .setProductType(BillingClient.ProductType.SUBS)
                        .build(),
                (result, purchases) -> {
                    if (result.getResponseCode()
                            != BillingClient.BillingResponseCode.OK) {
                        if (userAction) listener.onError(true);
                        return;
                    }
                    boolean[] state = handlePurchases(purchases);
                    listener.onOwnership(state[0], state[1], userAction);
                });
    }

    @Override
    public void onPurchasesUpdated(BillingResult result,
                                   List<Purchase> purchases) {
        int code = result.getResponseCode();
        if (code == BillingClient.BillingResponseCode.OK
                && purchases != null) {
            boolean[] state = handlePurchases(purchases);
            listener.onOwnership(state[0], state[1], true);
        } else if (code
                == BillingClient.BillingResponseCode.USER_CANCELED) {
            // Cancelling the sheet changes nothing owned.
            listener.onCancelled();
        } else if (code
                == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) {
            queryOwnership(true);
        } else {
            listener.onError(true);
        }
    }

    /**
     * Acknowledge purchased pro_monthly; return
     * {owned, pending} for the caller's PRO decision.
     */
    private boolean[] handlePurchases(List<Purchase> purchases) {
        boolean owned = false;
        boolean pending = false;
        if (purchases != null) {
            for (Purchase p : purchases) {
                boolean hasProduct = p.getProducts()
                        .contains(AdsConfig.PRO_PRODUCT_ID);
                if (ProLogic.purchasePending(hasProduct,
                        p.getPurchaseState())) {
                    pending = true;
                    continue;
                }
                // v1.25 hardening: only a PURCHASED
                // pro_monthly with Play signature + original
                // JSON grants PRO; anything else is ignored.
                if (!ProLogic.purchaseGrantsPro(hasProduct,
                        p.getPurchaseState(),
                        p.getSignature() != null
                                && !p.getSignature().isEmpty(),
                        p.getOriginalJson() != null
                                && !p.getOriginalJson().isEmpty())) {
                    continue;
                }
                owned = true;
                if (!p.isAcknowledged() && client != null) {
                    client.acknowledgePurchase(
                            AcknowledgePurchaseParams.newBuilder()
                                    .setPurchaseToken(p.getPurchaseToken())
                                    .build(),
                            r -> { });
                }
            }
        }
        return new boolean[]{owned, pending};
    }

    public void end() {
        if (client != null) {
            try { client.endConnection(); } catch (Exception ignored) { }
            client = null;
        }
    }
}
